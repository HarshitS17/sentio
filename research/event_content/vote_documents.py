"""Offline shareholder-vote extraction from complete, reviewed Form 8-K HTML documents."""
import argparse
from collections import Counter
from dataclasses import dataclass, field
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import urlsplit

from filing_html import FilingHTML, Element, grid, table_rows, visible_units
from vote_extract import clock
from vote_tables import OUTCOMES, PROPOSAL_HEADERS, QUALIFIED, RESULT_HEADERS, normalize

VERSION = "8k-document-votes-v1"
MAX_BYTES = 2_000_000
SEC_REUSE = "https://www.sec.gov/about/webmaster-frequently-asked-questions"
ARCHIVE_CARD = "https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR"
SECTION = re.compile(r"^item\s+(\d\.\d\d)\b", re.I)
NUMBERED = re.compile(
    r"^(?:\([a-z]\)\s*)?(?:company\s+)?(?:proposal|item|resolution)\s+(?:no\.?\s*)?"
    r"\(?(\d+[a-z]?)\)?\s*(?:[:.\-–—]\s*|\s+)(.+)$", re.I)
BARE_NUMBER = re.compile(r"^(\d+[a-z]?)\.\s+(.{4,})$", re.I)
WORD_NUMBER = re.compile(r"^matter (one|two|three|four|five|six|seven|eight|nine|ten)\.\s+(.+)$", re.I)
NUMBER_WORDS = {word: str(i) for i, word in enumerate(
    "one two three four five six seven eight nine ten".split(), 1)}
HEADING = re.compile(r"^(?:share(?:holder|owner) proposal\s*:|advisory (?:vote|approval)|"
                     r"ratification of|approval of|election of director)", re.I)
BALLOT_HEADERS = {"for", "against", "votes for", "votes against", "abstain", "abstentions",
                  "withheld", "broker non votes", "votes cast for", "votes cast against",
                  "number of shares voted for", "number of shares voted against",
                  "number of votes cast in favor", "number of votes cast against",
                  "number of votes withheld", "number of broker non votes"}
DECLARATION = re.compile(
    r"\b(?:was|were)\s+(not approved|not passed|approved|ratified|rejected|defeated|passed)\b", re.I)
CO_REGISTRANT = re.compile(r"combined form 8-k.{0,120}filed separately|co-registrant", re.I)
UNCONFIRMED = re.compile(r"\b(?:preliminary|provisional|uncertified|not final)\b", re.I)


@dataclass
class Proposal:
    title: str
    number: str | None
    origin: Element
    facts: list = field(default_factory=list)
    conflict: bool = False


def read_document(root, row):
    source = urlsplit(row["url"])
    cik = re.fullmatch(r"SEC_CIK:(\d{10})", row["issuer"])
    # The origin is the filing or its index. A separately published corpus may supply the bytes.
    if (source.scheme != "https" or source.netloc != "www.sec.gov" or not cik
            or not source.path.startswith(f"/Archives/edgar/data/{int(cik[1])}/")
            or source.query or source.fragment):
        raise ValueError("Unreviewed filing URL or CIK")
    if row["permission_evidence"] == ARCHIVE_CARD:
        archive = urlsplit(row["acquisition_url"])
        if (archive.scheme != "https" or archive.netloc != "huggingface.co"
                or not re.fullmatch(r"/datasets/TeraflopAI/SEC-EDGAR/resolve/[0-9a-f]{40}/8-K/[^/]+\.parquet",
                                    archive.path)):
            raise ValueError("Unpinned archive source")
    elif row["permission_evidence"] != SEC_REUSE or row["acquisition_url"] != row["url"]:
        raise ValueError("Full-document processing grant missing")
    receipt = clock(row["ingested_at"])
    source_clocks = (clock(row.get("accepted_at")), clock(row.get("published_at")))
    if receipt is None or any(stamp and stamp > receipt for stamp in source_clocks):
        raise ValueError("Invalid document chronology")
    path = (root / row["file"]).resolve()
    if path.parent != root.resolve():
        raise ValueError("Document must be next to its manifest")
    with path.open("rb") as stream:
        data = stream.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES or hashlib.sha256(data).hexdigest() != row["sha256"]:
        raise ValueError("Oversized document or checksum mismatch")
    return data.decode("utf-8")


def heading_title(text):
    match = NUMBERED.fullmatch(text) or BARE_NUMBER.fullmatch(text) or WORD_NUMBER.fullmatch(text)
    if match:
        number, label = match.groups()
        # A status statement in the same block can follow the heading after a period.
        title = re.split(r"\.\s+(?=(?:The|This|Each|Shareholders|Stockholders)\b)",
                         label, maxsplit=1, flags=re.I)[0].rstrip(".:")
        return NUMBER_WORDS.get(number.lower(), number.lower()), title
    if len(text) <= 200 and HEADING.match(text) and not DECLARATION.search(text):
        return None, text.rstrip(".:")
    return None


def span(node):
    return [node.start, node.end]


def identify(proposals, number, title, origin):
    title_key = normalize(title)
    matches = [p for p in proposals if (number and p.number == number)
               or (title_key and normalize(p.title) == title_key)]
    if len(matches) > 1:
        for proposal in matches:
            proposal.conflict = True
        return None
    if matches:
        proposal = matches[0]
        if ((number and proposal.number and proposal.number != number)
                or (title_key and normalize(proposal.title) != title_key)):
            proposal.conflict = True
            return None
        if number and not proposal.number:
            proposal.number = number
        return proposal
    if not title_key:
        return None
    proposal = Proposal(title, number, origin)
    proposals.append(proposal)
    return proposal


def table_layout(row):
    labels = [normalize(cell.text) if cell else "" for cell in row]
    result = [i for i, label in enumerate(labels) if label in RESULT_HEADERS]
    identifiers = [i for i, label in enumerate(labels) if label in PROPOSAL_HEADERS]
    ballots = len(set(labels) & BALLOT_HEADERS)
    return result, identifiers, ballots


def row_identity(cells):
    number, title = None, None
    for cell in cells:
        text = cell.text
        if match := heading_title(text):
            # A title-only heading supplies the title, a combined header supplies both.
            row_number, name = match
        elif re.fullmatch(r"\d+[a-z]?", normalize(text)):
            row_number, name = normalize(text), None
        elif text:
            row_number, name = None, text
        else:
            continue
        if (row_number and number and number != row_number) or (name and title and normalize(name) != normalize(title)):
            return None
        number, title = row_number or number, name or title
    return number, title


def read_table(node, current, proposals, diagnostics):
    try:
        rows = grid(node)
    except ValueError:
        diagnostics["MALFORMED_TABLE"] += 1
        return
    header = None
    relevant = False
    heading_rows = []
    for row_index, row in enumerate(rows):
        result, identifiers, ballots = table_layout(row)
        if result or ballots >= 2:
            relevant = True
            header = (row, result, identifiers)
            continue
        if header is None:
            continue
        header_row, results, ids = header
        if len(results) != 1 or not any(row):
            continue
        index = results[0]
        cell = row[index]
        if cell is None or cell.attrs.get("rowspan", "1") != "1" or sum(part is cell for part in row) > 1:
            continue
        identifiers = list({(part.start, part.end): part for i in ids if (part := row[i])}.values())
        if ids:
            identity = row_identity(identifiers)
            if identity is None or not identifiers:
                diagnostics["AMBIGUOUS_PROPOSAL_ROW"] += 1
                continue
            row_number, title = identity
            proposal = identify(proposals, row_number, title or "", identifiers[0])
        else:
            # A sole labeled result is safe under the current heading. A director or
            # other unlabeled row-name column does not identify the agenda item.
            named_columns = [part for i, part in enumerate(header_row)
                             if i != index and part and normalize(part.text)
                             and normalize(part.text) not in BALLOT_HEADERS
                             and not part.text.strip().startswith("%")]
            if named_columns or any(part and part.text and not re.search(r"\d", part.text)
                                   and normalize(part.text) not in {"n a", "na"}
                                   and part.text not in {"—", "-", "–"}
                                   for i, part in enumerate(row) if i != index):
                continue
            proposal = current
            identifiers = [current.origin] if current else []
        if not proposal or QUALIFIED.search(cell.text):
            continue
        outcome = OUTCOMES.get(cell.text.casefold())
        if outcome:
            proof = (outcome, {
                "proposal_spans": [span(part) for part in identifiers],
                "outcome_span": span(cell), "result_header_span": span(header_row[index]),
                "table_span": span(node), "row": row_index + 1, "column": index + 1,
                "html_id": node.attrs.get("id"), "evidence_kind": "RESULT_CELL",
            })
            if ids:
                proposal.facts.append(proof)
            else:
                heading_rows.append(proof)
    if len(heading_rows) == 1:
        current.facts.extend(heading_rows)
    elif heading_rows:
        diagnostics["AMBIGUOUS_HEADING_TABLE"] += 1
    if relevant:
        diagnostics["VOTING_TABLES"] += 1


def layout_heading(block):
    if block.tag != "table":
        return None
    rows = table_rows(block)
    populated = [cell for row in rows for cell in row if cell.text]
    if not (1 <= len(populated) <= 2):
        return None
    if any(normalize(cell.text) in RESULT_HEADERS | BALLOT_HEADERS for cell in populated):
        return None
    text = " ".join(cell.text for cell in populated)
    if SECTION.match(text) or heading_title(text):
        return Element("div", block.start, block.end, content=[text])
    return None


def extract(html):
    diagnostics = Counter()
    tree = FilingHTML(html)
    blocks = [layout_heading(b) or b for b in visible_units(tree.root)]
    start = next((i for i, block in enumerate(blocks)
                  if block.tag != "table" and (m := SECTION.match(block.text)) and m[1] == "5.07"), None)
    if start is None:
        return [], {"VOTE_SECTION_MISSING": 1}
    section = []
    for block in blocks[start + 1:]:
        if block.tag != "table" and (SECTION.match(block.text) or re.match(r"^signatures?\b", block.text, re.I)):
            break
        section.append(block)
    if any(CO_REGISTRANT.search(block.text) for block in blocks):
        return [], {"MULTIPLE_REGISTRANTS": 1}
    if any(UNCONFIRMED.search(block.text) for block in section if block.tag != "table"):
        return [], {"PRELIMINARY_SECTION": 1}

    proposals = []
    current = None
    for block in section:
        if block.tag == "table":
            read_table(block, current, proposals, diagnostics)
            continue
        heading = heading_title(block.text)
        if heading:
            current = identify(proposals, *heading, block)
        elif block.tag in {"h1", "h2", "h3", "h4", "h5", "h6"}:
            current = None
        if not current or QUALIFIED.search(block.text):
            continue
        normalized_text = normalize(block.text)
        begins_with_subject = normalized_text.startswith(("this proposal ", "the proposal ",
                                                         "this resolution ", "the resolution ",
                                                         "this amendment ", "the amendment "))
        matches_named_subject = (normalize(current.title) and
                                 normalized_text.startswith(normalize(current.title) + " "))
        if heading or begins_with_subject or matches_named_subject:
            statements = list(DECLARATION.finditer(block.text))
            if len(statements) == 1:
                current.facts.append((OUTCOMES[statements[0][1].lower()], {
                    "proposal_spans": [span(current.origin)], "outcome_span": span(block),
                    "evidence_kind": "DECLARATION_BLOCK",
                }))
            elif statements:
                current.conflict = True

    outputs = []
    for proposal in proposals:
        values = {value for value, _ in proposal.facts}
        result = {"proposal_number": proposal.number, "title": proposal.title,
                  "title_span": span(proposal.origin), "declared_outcome": None,
                  "derived_outcome": None, "status": "ABSTAIN"}
        if proposal.conflict or len(values) > 1:
            result["reason"] = "CONFLICTING_EVIDENCE"
        elif values:
            result.update(status="EXTRACTED", declared_outcome=next(iter(values)),
                          evidence=[proof for _, proof in proposal.facts])
        else:
            result["reason"] = "NO_SAFE_DECLARATION"
        outputs.append(result)
    return outputs, dict(diagnostics)


def run(manifest):
    data = json.loads(manifest.read_text(encoding="utf-8"))
    outputs = {}
    for row in data:
        if row["id"] in outputs:
            raise ValueError("Duplicate filing ID")
        html = read_document(manifest.parent, row)
        proposals, diagnostics = extract(html)
        outputs[row["id"]] = {
            "source": {name: row.get(name) for name in (
                "url", "issuer", "sha256", "acquisition_url", "permission_evidence",
                "accepted_at", "published_at", "ingested_at")},
            "offset_unit": "unicode_codepoint_in_utf8_document",
            "proposals": proposals, "diagnostics": diagnostics,
        }
    return {"version": VERSION, "filings": outputs}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    args = parser.parse_args()
    print(json.dumps(run(args.manifest), indent=2, sort_keys=True))
