"""Offline hybrid extractor for declared shareholder voting outcomes."""
import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re

from filing_html import Element, FilingHTML, table_rows, visible_units
import vote_documents as v1
import vote_documents_v2 as v2
from vote_tables import QUALIFIED, normalize

VERSION = "hybrid-declared-votes-v1"
ACTIVE = re.compile(
    r"^(?:the\s+)?(?:(?:company[’']s\s+)?(?:shareholders|stockholders)\s+)?"
    r"(?:voted\s+to\s+)?(?P<verb>did not approve|did not pass|approved|ratified|"
    r"re-elected|elected|rejected|defeated|adopted|passed)\b\s*,?\s*(?P<subject>.+)$", re.I)
CONTEXTUAL = re.compile(
    r"^(?:as a result,?\s*)?(?:this|the)\s+(?:proposal|resolution)\s+(?:was|were)\s+"
    r"(?P<verb>not approved|not passed|approved|ratified|rejected|defeated|adopted|passed)\b", re.I)
GROUP = re.compile(
    r"^(?:at the (?:annual |special )?meeting,?\s+)?(?:all|each)\s+(?:of\s+)?(?:the\s+)?"
    r"(?:proposals|matters)(?:\s+(?:voted on|submitted(?: for approval)?|presented|described below)"
    r"(?:\s+at the (?:annual |special )?meeting)?)?\s+(?:was|were)\s+"
    r"(?P<verb>approved|adopted|not approved|rejected|defeated)"
    r"(?:\s+by\s+(?:the\s+)?(?:company[’']s\s+)?(?:stockholders|shareholders))?\.?$", re.I)
MARKER = re.compile(r"(?<!\w)\(([0-9]+|[ivxlc]+)\)\s+", re.I)
AGENDA_INTRO = re.compile(r"\b(?:shareholders|stockholders|agenda|proposals|matters)\b", re.I)
COUNT = re.compile(
    r"\b(?:(?:voted on|voted upon|considered)\s+(?:the following\s+)?(?P<a>\w+)"
    r"\s+(?:proposals|matters)|(?P<b>\w+)\s+(?:proposals|matters)\s+were\s+"
    r"(?:voted on|voted upon|submitted))\b", re.I)
NEGATIVE = {"did not approve", "did not pass", "not approved", "not passed", "rejected", "defeated"}
UNCERTAIN = re.compile(r"\b(?:proposal\b.{0,120}\b(?:moot|withdrawn|not acted upon|"
                       r"not voted on|not submitted)|preliminary|uncertified|hypothetical|"
                       r"recommended|would have|subject to|unless|pending|expected)\b", re.I)
NONBINARY = re.compile(r"\b(?:frequency|one year|two years|three years)\b", re.I)
TALLIES = re.compile(r"\b(?:votes? for|for against|for withheld|broker non.votes?)\b", re.I)
SECOND_DISPOSITION = re.compile(
    r"\b(?:not approved|not passed|was approved|were approved|was rejected|were rejected|"
    r"was defeated|were defeated|and approved|and rejected|but)\b", re.I)


@dataclass(frozen=True)
class Clause:
    number: str
    title: str
    text: str
    block: Element


@dataclass(frozen=True)
class Candidate:
    number: str
    title: str
    outcome: str
    method: str
    text: str
    evidence: Element
    agenda: Element


def section(html):
    """Return scope-checked filing blocks and no outcome interpretation."""
    units = [v2.layout_heading(b) or b for b in visible_units(FilingHTML(html).root)]
    if any(v1.CO_REGISTRANT.search(unit.text) for unit in units):
        return [], "MULTIPLE_REGISTRANTS"
    start = next((i for i, unit in enumerate(units) if unit.tag != "table"
                  and (match := v1.SECTION.match(unit.text)) and match[1] == "5.07"), None)
    if start is None:
        return [], "VOTE_SECTION_MISSING"
    blocks = []
    for unit in units[start + 1:]:
        if unit.tag != "table" and (v1.SECTION.match(unit.text) or re.match(r"^signatures?\b", unit.text, re.I)):
            break
        blocks.append(unit)
    if any(v1.UNCONFIRMED.search(b.text) for b in blocks):
        return [], "PRELIMINARY_SECTION"
    return blocks, None


def clauses(block, previous):
    """Only an unbroken sequence of parenthesized ordinals is treated as an inline agenda."""
    marks = list(MARKER.finditer(block.text))
    if len(marks) < 2 or [v2.number_key(m[1]) for m in marks] != [str(i) for i in range(1, len(marks)+1)]:
        return []
    if not AGENDA_INTRO.search(block.text[:marks[0].start()] or previous):
        return []
    output = []
    for i, mark in enumerate(marks):
        end = marks[i+1].start() if i+1 < len(marks) else len(block.text)
        phrase = block.text[mark.end():end].strip(" :;,.")
        phrase = re.sub(r"\band$", "", phrase, flags=re.I).rstrip(" ;,.")
        if not phrase:
            return []
        active = ACTIVE.fullmatch(phrase)
        output.append(Clause(str(i+1), (active["subject"] if active else phrase).rstrip(".;:"),
                             phrase, block))
    return output


def inventory(blocks):
    """Collect filing-local agenda identities and associated structural evidence."""
    by_number, collisions = {}, set()
    inline = []
    current = None
    nearby, declarations = [], []
    counts = []
    previous = ""
    for block in blocks:
        if block.tag == "table":
            if not any(TALLIES.search(" ".join(cell.text for cell in row)) for row in table_rows(block)):
                current = None
            continue
        if match := COUNT.search(block.text):
            key = match["a"] or match["b"]
            count = int(key) if key.isdecimal() else v1.NUMBER_WORDS.get(key.casefold())
            if count:
                counts.append((int(count), block))
        if group := GROUP.fullmatch(block.text):
            declarations.append((block, group))
        listed = clauses(block, previous)
        # Inline enumerations describe several independent proposals, so the next
        # generic outcome cannot inherit the last one by proximity.
        if listed:
            inline.extend(listed)
            current = None
        elif parsed := v2.heading(block.text):
            number, label = parsed
            title = v2.title_before_result(label)
            current = Clause(number, title, label, block) if number and title else None
            if current:
                listed = [current]
        elif current and CONTEXTUAL.match(block.text):
            nearby.append((current, block))
            current = None
        else:
            current = None
        for item in listed:
            old = by_number.setdefault(item.number, item)
            if normalize(old.title) != normalize(item.title):
                collisions.add(item.number)
        previous = block.text
    return by_number, collisions, inline, nearby, declarations, counts


def polarity(verb):
    return "REJECTED" if verb.casefold() in NEGATIVE else "APPROVED"


def propose(by_number, inline, nearby, declarations):
    """Semantic proposals are hypotheses until the verifier rechecks the source."""
    for item in inline:
        if active := ACTIVE.fullmatch(item.text):
            yield Candidate(item.number, item.title, polarity(active["verb"]), "INLINE",
                            item.text, item.block, item.block)
    for item, block in nearby:
        if match := CONTEXTUAL.match(block.text):
            yield Candidate(item.number, item.title, polarity(match["verb"]), "CONTEXTUAL",
                            block.text, block, item.block)
    for block, group in declarations:
        for item in by_number.values():
            yield Candidate(item.number, item.title, polarity(group["verb"]), "GROUP",
                            block.text, block, item.block)


def on_source(html, node, phrase):
    """Re-read the proposed raw source range before accepting its compacted text."""
    start, end = node.start, node.end
    if not 0 <= start < end <= len(html):
        return False
    text = FilingHTML(html[start:end]).root.text
    return normalize(phrase) in normalize(text)


def verify(html, candidate, agenda, collisions, counts, section_text):
    if candidate.number in collisions:
        return "AMBIGUOUS_AGENDA_ID"
    if UNCERTAIN.search(candidate.text) or QUALIFIED.search(candidate.text):
        return "QUALIFIED_DECLARATION"
    if candidate.method == "INLINE":
        match = ACTIVE.fullmatch(candidate.text)
        if match and (SECOND_DISPOSITION.search(match["subject"]) or NONBINARY.search(match["subject"])):
            return "AMBIGUOUS_INLINE_DISPOSITION"
    elif candidate.method == "CONTEXTUAL":
        match = CONTEXTUAL.match(candidate.text)
        if (candidate.agenda.end > candidate.evidence.start
                or not match or SECOND_DISPOSITION.search(candidate.text[match.end():])):
            return "AMBIGUOUS_CONTEXT"
    elif candidate.method == "GROUP":
        match = GROUP.fullmatch(candidate.text)
        count = len(agenda)
        if (count < 2 or {n for n, _ in counts} != {count} or collisions
                or set(agenda) != {str(i) for i in range(1, count+1)}
                or any(NONBINARY.search(item.title) for item in agenda.values())
                or UNCERTAIN.search(section_text)):
            return "GROUP_SCOPE_UNVERIFIED"
        if (any(not on_source(html, block, block.text) for _, block in counts)
                or any(not on_source(html, item.block, item.title) for item in agenda.values())):
            return "SOURCE_SPAN_MISMATCH"
    else:
        return "UNRECOGNIZED_CANDIDATE_METHOD"
    if not match or polarity(match["verb"]) != candidate.outcome:
        return "UNSUPPORTED_OUTCOME"
    if not on_source(html, candidate.evidence, candidate.text) or not on_source(html, candidate.agenda, candidate.title):
        return "SOURCE_SPAN_MISMATCH"
    return None


def proposal_record(number, item):
    return {"proposal_number": number, "title": item.title, "title_span": v1.span(item.block),
            "declared_outcome": None, "derived_outcome": None, "status": "ABSTAIN",
            "reason": "NO_SAFE_DECLARATION"}


def extract(html):
    blocks, scope_error = section(html)
    if scope_error:
        queue = [] if scope_error == "VOTE_SECTION_MISSING" else [{"reason": scope_error}]
        return [], {"classification": scope_error, "review_queue": queue}
    base, diagnostics = v2.extract(html)
    agenda, collisions, inline, nearby, declarations, counts = inventory(blocks)
    numbered = {p["proposal_number"]: p for p in base if p["proposal_number"]}
    outputs = list(base)
    queue = []
    for number, item in agenda.items():
        if number not in numbered:
            numbered[number] = proposal_record(number, item)
            outputs.append(numbered[number])
    evidence = {}
    incomplete_group = False
    section_text = " ".join(b.text for b in blocks if b.tag != "table")
    # A later correction, withdrawal or inability to certify can invalidate an earlier
    # declaration. Preserve the agenda for review and suppress outcomes in this filing.
    if UNCERTAIN.search(section_text):
        for proposal in outputs:
            proposal.update(status="ABSTAIN", declared_outcome=None, reason="QUALIFIED_SECTION")
            proposal.pop("evidence", None)
        return outputs, dict(diagnostics, review_queue=[{"reason": "QUALIFIED_SECTION"}])

    for candidate in propose(agenda, inline, nearby, declarations):
        issue = numbered[candidate.number]
        reason = verify(html, candidate, agenda, collisions, counts, section_text)
        # A different named resolution with the same identifier needs human review.
        first, second = normalize(issue["title"] or ""), normalize(candidate.title)
        if first and second not in first and first not in second:
            reason = "CONFLICTING_PROPOSAL_TITLE"
        if reason:
            queue.append({"proposal_number": candidate.number, "reason": reason,
                          "evidence_span": v1.span(candidate.evidence)})
            if candidate.method == "GROUP":
                incomplete_group = True
            if reason == "CONFLICTING_PROPOSAL_TITLE":
                issue["reason"] = "CONFLICTING_EVIDENCE"
            continue
        proof = {"evidence_kind": "SEMANTIC_" + candidate.method,
                 "proposal_spans": [v1.span(candidate.agenda)], "outcome_span": v1.span(candidate.evidence)}
        if candidate.method == "GROUP":
            proof["scope_spans"] = [v1.span(block) for _, block in counts]
            proof["agenda_spans"] = [v1.span(item.block) for item in agenda.values()]
        evidence.setdefault(candidate.number, []).append((candidate.outcome, proof))

    contrary_group = False
    for number, facts in evidence.items():
        issue = numbered[number]
        outcomes = {value for value, _ in facts} | {issue["declared_outcome"]}
        outcomes.discard(None)
        if any(proof["evidence_kind"] == "SEMANTIC_GROUP" for _, proof in facts):
            contrary_group |= len(outcomes) > 1 or issue.get("reason") == "CONFLICTING_EVIDENCE"
    if contrary_group:
        queue.append({"reason": "CONTRADICTED_GROUP_DECLARATION"})
    for number, issue in numbered.items():
        facts = evidence.get(number, [])
        outcomes = {outcome for outcome, _ in facts}
        if issue["declared_outcome"]:
            outcomes.add(issue["declared_outcome"])
        if number in collisions or len(outcomes) > 1 or issue.get("reason") == "CONFLICTING_EVIDENCE":
            issue.update(declared_outcome=None, status="ABSTAIN", reason="CONFLICTING_EVIDENCE")
            issue.pop("evidence", None)
            continue
        proofs = [proof for _, proof in facts if proof["evidence_kind"] != "SEMANTIC_GROUP"
                  or not (incomplete_group or contrary_group)]
        if proofs:
            issue.update(declared_outcome=next(iter(outcomes)), status="EXTRACTED",
                         evidence=issue.get("evidence", []) + proofs)
            issue.pop("reason", None)
    queue.extend({"proposal_number": p["proposal_number"], "reason": p.get("reason", "NO_SAFE_DECLARATION"),
                  "title_span": p["title_span"]} for p in outputs if p["status"] == "ABSTAIN")
    if not outputs:
        queue.append({"reason": "AGENDA_NOT_SEGMENTED"})
    return outputs, dict(diagnostics, review_queue=queue)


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
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("manifest", type=Path)
    args = p.parse_args()
    print(json.dumps(run(args.manifest), indent=2, sort_keys=True))
