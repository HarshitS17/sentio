"""Freeze the local V8/V10 import ledger for integrity research only."""
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

from pipeline import authorize, instant

VERSION = "historical-import-integrity-v1"
FIXTURE_SOURCE = "FIXTURE_NSE_HISTORY"
MAX_FILE_ROWS = 20_000
REGISTRY = Path(__file__).resolve().parents[1] / "src/main/resources/market/historical-import-grants.json"


def approved_policy(source):
    grants = [g for g in json.loads(REGISTRY.read_bytes()) if g["source"] == source]
    if len(grants) != 1:
        raise ValueError("DENIED: missing unique reviewed export grant")
    grant, = grants
    expected = {"SYNTHETIC": ("SELF_CREATED_SYNTHETIC", "DISPOSABLE_TEST_DATABASE"),
                "REAL": ("VERIFIED_FOR_RESEARCH", "LOCAL_APPEND_ONLY_ARCHIVE_PERMITTED")}
    if ((grant["licenseStatus"], grant["retention"]) != expected.get(grant["kind"])
            or not grant["evidence"] or not grant["attribution"]
            or not {"read", "local_export"}.issubset(grant["permittedOperations"])):
        raise ValueError("DENIED: export uses or retention are unapproved")
    return grant


def research_policy(grant):
    # This integrity export never delegates modeling rights, even under a broader source licence.
    permitted = set(grant["permittedOperations"]) & {"read", "integrity_check", "local_export"}
    return {"source_url": grant["provenance"], "license_status": grant["licenseStatus"],
            "permitted_operations": sorted(permitted), "rights_attestation": grant["evidence"],
            "attribution": grant["attribution"], "retention": grant["retention"]}


def encoded(value):
    return (json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False) + "\n").encode()


def export_snapshot(source, cutoff, output, env=None):
    current = approved_policy(source)
    policy = research_policy(current)
    authorize(policy, "local_export", "RESEARCH")
    as_of = instant(cutoff)
    if as_of is None:
        raise ValueError("Explicit cutoff required")
    # One read-only snapshot for the database clock, immutable revisions and file receipts.
    sql = """
        BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
        SET LOCAL TIME ZONE 'UTC';
        SELECT json_build_object('database', current_database(), 'clock', transaction_timestamp());
        SELECT json_build_object('id',p.observation_id,'source',p.source_id,'key',r.record_key,
          'security_key',p.security_key,'revision',r.revision,'supersedes',p.supersedes_id,
          'published_at',p.source_event_at,'first_seen_at',p.first_seen_at,'ingested_at',p.ingested_at,
          'payload',r.payload,'type',f.record_type,'file',f.file_sha256,'operator',f.operator_id,
          'original_sha256',f.original_sha256,'mapping_ref',f.mapping_ref,'validation',f.validation,
          'file_imported_at',f.imported_at,'line',r.row_number,'outcome',r.outcome,'policy',f.policy,
          'classification',d.event_category,'classification_version',d.classification_version,
          'classification_basis',d.classification_basis,
          'title_classification',CASE WHEN d.observation_id IS NOT NULL THEN p.action_type END)
        FROM historical_import_files f JOIN historical_import_rows r USING(source_id,file_sha256)
        JOIN prospective_observations p ON p.observation_id=r.observation_id AND p.source_id=f.source_id
        LEFT JOIN corporate_disclosure_details d ON d.observation_id=p.observation_id
        WHERE f.source_id=:'source' AND p.ingested_at<=:'cutoff'::timestamptz
          AND p.ticker IN (SELECT jsonb_array_elements_text(:'symbols'::jsonb))
          AND f.record_type IN (SELECT jsonb_array_elements_text(:'types'::jsonb))
          AND f.imported_at<=:'cutoff'::timestamptz
        ORDER BY r.record_key COLLATE "C",r.revision,f.file_sha256,r.row_number LIMIT :limit;
        COMMIT;
    """
    result = subprocess.run(["psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                             "-v", f"source={source}", "-v", f"cutoff={as_of.isoformat()}",
                             "-v", "symbols=" + json.dumps(current["symbols"]), "-v", "types=" + json.dumps(current["types"]),
                             "-v", f"limit={MAX_FILE_ROWS + 1}"], input=sql, text=True,
                            capture_output=True, env=env, timeout=90, check=True)
    lines = result.stdout.splitlines()
    context = json.loads(lines[0])
    if (current["kind"] == "SYNTHETIC" and not context["database"].startswith("sentio_fixture_")) or as_of > instant(context["clock"]):
        raise ValueError("Fixture database and elapsed cutoff required")
    if len(lines) - 1 > MAX_FILE_ROWS:
        raise ValueError("Export row limit exceeded")
    records, files, latest = {}, {}, {}
    for line in lines[1:]:
        row = json.loads(line)
        grant = row.pop("policy")
        if (grant["kind"] != current["kind"] or grant["source"] != source
                or row["payload"]["symbol"] not in current["symbols"] or row["type"] not in current["types"]
                or grant["evidence"] != current["evidence"] or grant["retention"] != current["retention"]
                or grant["licenseStatus"] != current["licenseStatus"]):
            raise ValueError("Stored grant disagrees with current issuer, rights or dataset scope")
        receipt_policy = research_policy(grant)
        authorize(receipt_policy, "local_export", "RESEARCH")
        file_hash = row.pop("file")
        files[file_hash] = {"original_sha256": row.pop("original_sha256"), "mapping_ref": row.pop("mapping_ref"),
                            "validation": row.pop("validation"), "operator": row.pop("operator"), "imported_at": row.pop("file_imported_at"),
                            "policy": receipt_policy, "record_type": row["type"]}
        membership = {"sha256": file_hash, "record": row.pop("line"), "outcome": row.pop("outcome")}
        record = records.setdefault(row["id"], row)
        record.setdefault("files", []).append(membership)
        latest[row["key"]] = row["id"]
    for record in records.values():
        record["latest_visible"] = latest[record["key"]] == record["id"]
        record["quality"] = "IMPORT_VALIDATED"
        if record["type"] == "PRICE":
            record.update(adjusted_close=None, adjustment_status="UNADJUSTED")
    content = b"".join(encoded(row) for row in records.values())
    manifest = {"schema": VERSION, "dataset_kind": current["kind"], "mode": "RESEARCH", "source": source,
                "cutoff": as_of.isoformat(), "eligibility": "INTEGRITY_ONLY", "observations": len(records),
                "logical_records": len(latest), "source_files": files,
                "sources": {source: policy},
                "clock_policy": "V8 database receipt and V10 file completion must both precede or equal cutoff",
                "records_sha256": hashlib.sha256(content).hexdigest()}
    if output.exists():
        raise ValueError("Output directory already exists")
    output.parent.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix=".import-export-", dir=output.parent))
    try:
        (work / "records.jsonl").write_bytes(content)
        metadata = encoded(manifest)
        (work / "manifest.json").write_bytes(metadata)
        (work / "manifest.sha256").write_text(hashlib.sha256(metadata).hexdigest() + "  manifest.json\n")
        os.rename(work, output)
    finally:
        if work.exists():
            shutil.rmtree(work)
    return manifest


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True)
    parser.add_argument("--cutoff", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(export_snapshot(args.source, args.cutoff, args.output), sort_keys=True))
