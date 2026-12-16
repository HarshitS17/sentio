"""Reconcile agenda proposal titles and declared voting results in complete Form 8-K HTML."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re

from filing_html import Element, FilingHTML, grid, table_rows, visible_units
import vote_documents as v1
from vote_tables import OUTCOMES, QUALIFIED, PROPOSAL_HEADERS, normalize

VERSION = "8k-document-votes-v2"
ROMAN = re.compile(r"(?:L?X{0,3}|XL|XC)(?:IX|IV|V?I{0,3})", re.I)
IDENTIFIER = r"(?:[0-9]+[a-z]?|[ivxlc]+)"
NUMBERED = re.compile(
    rf"^(?:(?:company\s+)?(?:proposal|item|resolution)\s+(?:no\.?\s*)?"
    rf"(?:\(({IDENTIFIER})\)|({IDENTIFIER}))\s*[:.)\-–—]?\s+|"
    rf"\(({IDENTIFIER})\)\s*[:.\-–—]?\s*)(.+)$", re.I
)
BARE_ID = re.compile(rf"^(?:\(({IDENTIFIER})\)|({IDENTIFIER}))$", re.I)
OUTCOME_SENTENCE = re.compile(r"\.\s*(?=(?:the|this|each|shareholders|stockholders)\b)", re.I)
GENERIC_SUBJECT = re.compile(r"^(?:this|the)\s+(?:proposal|resolution|amendment)\b", re.I)
SAFE_RESTATEMENT = re.compile(
    r"^(?:this|the)\s+(?:proposal|resolution|amendment)\s+(?:was|were)\b", re.I
)


def number_key(text):
    literal = text.casefold()
    if re.fullmatch(r"[0-9]+[a-z]?", literal):
        digits, ending = re.fullmatch(r"(\d+)([a-z]?)", literal).groups()
        return str(int(digits)) + ending
    if not literal or not ROMAN.fullmatch(literal):
        return None
    roman_values = {"i": 1, "v": 5, "x": 10, "l": 50, "c": 100}
    values = [roman_values[letter] for letter in literal]
    return str(sum(-value if i+1 < len(values) and value < values[i+1] else value
                   for i, value in enumerate(values)))


def heading(text):
    text = text.lstrip("•●▪· ")
    if match := NUMBERED.fullmatch(text):
        raw = next(value for value in match.groups()[:3] if value is not None)
        key = number_key(raw)
        return (key, match[4]) if key else None
    return v1.heading_title(text)


def title_before_result(label):
    if SAFE_RESTATEMENT.match(label):
        return ""
    parts = OUTCOME_SENTENCE.split(label, maxsplit=1)
    if len(parts) > 1 and v1.DECLARATION.search(parts[1]):
        return parts[0].rstrip(".: ")
    if declaration := v1.DECLARATION.search(label):
        return label[:declaration.start()].rstrip(".: ")
    return label.rstrip(".: ")


def identify(proposals, number, title, origin):
    """A result reference can resolve an existing number but cannot replace its title."""
    same_number = next((p for p in proposals if number and p.number == number), None)
    if same_number and not same_number.title and title:
        title_key = normalize(title)
        duplicate = next((p for p in proposals if p is not same_number
                          and normalize(p.title) == title_key), None)
        if duplicate:
            same_number.conflict = duplicate.conflict = True
            return None
        same_number.title, same_number.origin = title, origin
        return same_number
    if same_number and not title:
        return same_number
    if not title:
        if number:
            proposal = v1.Proposal("", number, origin)
            proposals.append(proposal)
            return proposal
        return None
    return v1.identify(proposals, number, title, origin)


def row_identity(cells):
    number, title = None, ""
    for cell in cells:
        label = cell.text
        if match := BARE_ID.fullmatch(label):
            parsed = number_key(match[1] or match[2])
            if parsed is None:
                return None
            row_number, name = parsed, ""
        elif match := heading(label):
            row_number, name = match
        else:
            row_number, name = None, label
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
    heading_evidence = []
    for row_number, row in enumerate(rows, 1):
        results, ids, ballots = v1.table_layout(row)
        if results or ids or ballots >= 2:
            relevant |= bool(results or ballots >= 2)
            header = (row, results, ids)
            continue
        if header is None:
            continue
        headers, results, ids = header
        if len(results) != 1:
            continue
        index = results[0]
        result = row[index]
        if result is None or sum(cell is result for cell in row) != 1 or result.attrs.get("rowspan", "1") != "1":
            continue
        outcome = OUTCOMES.get(result.text.casefold())
        if ids:
            identifiers = list({cell.start: cell for i in ids if (cell := row[i]) and cell.text}.values())
            identity = row_identity(identifiers)
            if identity is None or not identifiers:
                diagnostics["AMBIGUOUS_PROPOSAL_ROW"] += 1
                continue
            proposal = identify(proposals, *identity, identifiers[0])
        else:
            # In an unlabeled table, only a single declared row with tally columns
            # can inherit the immediately associated agenda title.
            tally_headers = v1.BALLOT_HEADERS | {"votes abstaining", "votes abstained", "votes withheld"}
            if not current or any(
                cell and normalize(cell.text) and normalize(cell.text) not in tally_headers
                and not cell.text.startswith("%")
                for i, cell in enumerate(headers) if i != index
            ) or any(
                cell and cell.text and not re.search(r"\d", cell.text)
                and normalize(cell.text) not in {"na", "n a"} and cell.text not in {"—", "–", "-"}
                for i, cell in enumerate(row) if i != index
            ):
                continue
            proposal, identifiers = current, [current.origin]
        if proposal and outcome:
            proof = (outcome, {
                "outcome_span": v1.span(result), "result_header_span": v1.span(headers[index]),
                "proposal_spans": [v1.span(cell) for cell in identifiers],
                "table_span": v1.span(node), "row": row_number, "column": index + 1,
                "html_id": node.attrs.get("id"), "evidence_kind": "RESULT_CELL",
            })
            if ids:
                proposal.facts.append(proof)
            else:
                heading_evidence.append(proof)
    if len(heading_evidence) == 1:
        current.facts.extend(heading_evidence)
    elif heading_evidence:
        diagnostics["AMBIGUOUS_HEADING_TABLE"] += 1
    if relevant:
        diagnostics["VOTING_TABLES"] += 1


def layout_heading(block):
    converted = v1.layout_heading(block)
    if converted or block.tag != "table":
        return converted
    populated = [cell for row in table_rows(block) for cell in row if cell.text]
    if 1 <= len(populated) <= 2 and not any(normalize(c.text) in
                                             v1.RESULT_HEADERS | v1.BALLOT_HEADERS | PROPOSAL_HEADERS
                                             for c in populated):
        text = " ".join(cell.text for cell in populated)
        if heading(text):
            return Element("div", block.start, block.end, content=[text])
    return None


def extract(html):
    blocks = [layout_heading(b) or b for b in visible_units(FilingHTML(html).root)]
    start = next((i for i, b in enumerate(blocks) if b.tag != "table"
                  and (m := v1.SECTION.match(b.text)) and m[1] == "5.07"), None)
    if start is None:
        return [], {"VOTE_SECTION_MISSING": 1}
    section = []
    for block in blocks[start+1:]:
        if block.tag != "table" and (v1.SECTION.match(block.text)
                                    or re.match(r"^signatures?\b", block.text, re.I)):
            break
        section.append(block)
    if any(v1.CO_REGISTRANT.search(block.text) for block in blocks):
        return [], {"MULTIPLE_REGISTRANTS": 1}
    if any(v1.UNCONFIRMED.search(block.text) for block in section):
        return [], {"PRELIMINARY_SECTION": 1}

    proposals, diagnostics = [], Counter()
    current = None
    for block in section:
        if block.tag == "table":
            read_table(block, current, proposals, diagnostics)
            continue
        parsed = heading(block.text)
        if parsed:
            number, label = parsed
            title = title_before_result(label)
            current = identify(proposals, number, title, block)
        elif block.tag in {"h1", "h2", "h3", "h4", "h5", "h6"}:
            current = None
        if not current or QUALIFIED.search(block.text):
            continue
        normalized_text = normalize(block.text)
        named = current.title and normalized_text.startswith(normalize(current.title) + " ")
        if parsed or GENERIC_SUBJECT.match(block.text) or named:
            statements = list(v1.DECLARATION.finditer(block.text))
            if len(statements) == 1:
                current.facts.append((OUTCOMES[statements[0][1].casefold()], {
                    "proposal_spans": [v1.span(block if parsed else current.origin)],
                    "outcome_span": v1.span(block), "evidence_kind": "DECLARATION_BLOCK",
                }))
            elif statements:
                current.conflict = True

    outputs = []
    for proposal in proposals:
        values = {value for value, _ in proposal.facts}
        output = {"proposal_number": proposal.number, "title": proposal.title or None,
                  "title_span": v1.span(proposal.origin) if proposal.title else None,
                  "declared_outcome": None, "derived_outcome": None, "status": "ABSTAIN"}
        if proposal.conflict or len(values) > 1:
            output["reason"] = "CONFLICTING_EVIDENCE"
        elif not proposal.title:
            output["reason"] = "AGENDA_TITLE_UNRESOLVED"
        elif values:
            output.update(status="EXTRACTED", declared_outcome=next(iter(values)),
                          evidence=[proof for _, proof in proposal.facts])
        else:
            output["reason"] = "NO_SAFE_DECLARATION"
        outputs.append(output)
    return outputs, dict(diagnostics)


def run(manifest):
    filings = {}
    for row in json.loads(manifest.read_text(encoding="utf-8")):
        if row["id"] in filings:
            raise ValueError("Duplicate filing ID")
        proposals, diagnostics = extract(v1.read_document(manifest.parent, row))
        filings[row["id"]] = {
            "source": {name: row.get(name) for name in (
                "url", "issuer", "sha256", "acquisition_url", "permission_evidence",
                "accepted_at", "published_at", "ingested_at")},
            "offset_unit": "unicode_codepoint_in_utf8_document",
            "proposals": proposals, "diagnostics": diagnostics,
        }
    return {"version": VERSION, "filings": filings}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    args = parser.parse_args()
    print(json.dumps(run(args.manifest), indent=2, sort_keys=True))
