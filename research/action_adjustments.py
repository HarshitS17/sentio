"""Arithmetic checks on reviewed action inputs. Never publishes or promotes a price series."""
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal
from fractions import Fraction
from zoneinfo import ZoneInfo


@dataclass(frozen=True)
class AdjustmentReview:
    security_key: str
    start: date
    end: date
    available_at: datetime
    methodology: str
    provenance: str
    actions_complete: bool


@dataclass(frozen=True)
class Action:
    security_key: str
    action_id: str
    kind: str
    effective: date | None
    available_at: datetime
    provenance: str
    new_shares: Decimal | None = None
    old_shares: Decimal | None = None


def backward_factor(review, actions, trade_date, basis_date, cutoff):
    """Return an exact historical price multiplier for trade_date on basis_date's share basis.

    SPLIT new_shares means total replacement shares. BONUS new_shares means additional shares.
    The caller supplies the latest visible version per action and affirmative coverage evidence.
    """
    if cutoff.utcoffset() is None:
        raise ValueError("Offset-aware cutoff required")
    if review is None:
        return "UNADJUSTED", None
    if (not review.provenance or not review.actions_complete or not review.security_key
            or review.methodology != "BACKWARD_SPLIT_BONUS_V1" or review.available_at.utcoffset() is None
            or basis_date > cutoff.astimezone(ZoneInfo("Asia/Kolkata")).date()
            or review.available_at > cutoff or not review.start <= trade_date <= basis_date <= review.end):
        return "INCOMPLETE", None
    factor = Fraction(1)
    seen = set()
    for action in actions:
        if (not action.action_id or action.action_id in seen or action.security_key != review.security_key
                or not action.provenance or action.available_at.utcoffset() is None or action.available_at > cutoff
                or action.effective is None):
            return "INCOMPLETE", None
        seen.add(action.action_id)
        if not trade_date < action.effective <= basis_date:
            continue
        if action.kind not in ("SPLIT", "BONUS"):
            return "INCOMPLETE", None
        shares = (action.old_shares, action.new_shares)
        if any(n is None or not n.is_finite() or n <= 0 for n in shares):
            return "INCOMPLETE", None
        old, new = map(Fraction, shares)
        factor *= old / (new if action.kind == "SPLIT" else old + new)
    return "FACTOR_VALIDATED", factor


def from_export(record, manifest):
    """Read one visible structured action with the source file and receipt that established it."""
    if (manifest.get("schema") != "historical-import-integrity-v1" or record["type"] != "ACTION"
            or record["quality"] != "IMPORT_VALIDATED" or not record["latest_visible"]):
        raise ValueError("A validated latest-visible import action is required")
    original, = [f for f in record["files"] if f["outcome"] in ("INSERTED", "REVISED")]
    file = manifest["source_files"][original["sha256"]]
    available = max(datetime.fromisoformat(t) for t in (file["imported_at"], record["ingested_at"]))
    fields = record["payload"]
    effective = date.fromisoformat(fields["effective_date"]) if fields["effective_date"] else None
    if effective is None and fields["effective_at"]:
        effective = datetime.fromisoformat(fields["effective_at"]).astimezone(ZoneInfo("Asia/Kolkata")).date()
    return Action(record["security_key"], fields["action_id"], fields["action_type"],
                  effective,
                  available, original["sha256"],
                  Decimal(fields["new_shares"]) if fields["new_shares"] else None,
                  Decimal(fields["old_shares"]) if fields["old_shares"] else None)
