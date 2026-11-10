"""Recheck rc15 SQL and predicates with synthetic data; not Android acceptance."""
from pathlib import Path
import collections
import json
import re
import sqlite3

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "android-app/app/src/main/java/cn/afei/jiji"
source = (JAVA / "data/local/AppDao.kt").read_text()
sql = re.search(r'@Query\("(SELECT \* FROM plans WHERE deletedAt IS NULL AND title LIKE :query[^\n]+)"\)\s+suspend fun queryPlans', source).group(1)
db = sqlite3.connect(":memory:")
db.executescript("CREATE TABLE plans(id TEXT,title TEXT,startDate TEXT,endDate TEXT,adjustmentsJson TEXT,createdAt INTEGER,deletedAt INTEGER); CREATE TABLE messages(id TEXT,turnId TEXT,role TEXT,createdAt INTEGER,archived INTEGER DEFAULT 0,deletedAt INTEGER);")
plans = [("food", "meal arrangement"), ("strength", "training strength"), ("aerobic", "training aerobic"), ("diet", "training routine")]
db.executemany("INSERT INTO plans VALUES(?,?, '2026-11-11','2027-02-03','[]',1,NULL)", plans)
def query(until, limit=20):
    return db.execute(sql, {"from": "2026-11-01", "until": until, "query": "%", "limit": limit}).fetchall()
default_count, future_count, first_page = len(query("2026-11-10")), len(query("2027-02-03")), len(query("2027-02-03", 2))
assert (default_count, future_count, first_page) == (0, 4, 2)
db.executemany("INSERT INTO messages(id,turnId,role,createdAt) VALUES(?,?,?,?)", [("delete-u", "delete", "user", 1000), ("delete-a", "delete", "assistant", 2010), ("check-u", "check", "user", 3000), ("check-a", "check", "assistant", 3010)])
cutoff = 2000
db.execute("UPDATE plans SET deletedAt=? WHERE id='food'", (cutoff,))
recent = db.execute("SELECT id,turnId,role,createdAt FROM messages WHERE archived=0 AND deletedAt IS NULL ORDER BY createdAt DESC,id DESC LIMIT 60").fetchall()
groups = collections.defaultdict(list)
for row in recent:
    if row[3] > cutoff:
        groups[row[1]].append(row)
kept = [r for group in groups.values() if {r[2] for r in group} >= {"user", "assistant"} for r in group]
assert db.execute("SELECT COUNT(*) FROM messages WHERE id='delete-u'").fetchone()[0] == 1
assert not any(r[0] == "delete-u" for r in kept)
remaining = db.execute("SELECT COUNT(*) FROM plans WHERE deletedAt IS NULL").fetchone()[0]
declared = [("plan", "delete")]
completed = [("plan", "delete")]
pending = []
for operation in declared:
    if operation in completed:
        completed.remove(operation)
    else:
        pending.append(operation)
assert not pending and remaining == 3
record_source = (JAVA / "domain/RecordService.kt").read_text()
assert 'val deletedSources = batch.mutations.any { it is Mutation.Delete }' in record_source
assert 'contextCutoffAt = if (forgetting || deletedSources) now()' in record_source
assert 'if (forgetting || deletedSources) dao.clearGuidance()' in record_source
result = {
    "baseline": "4c3e709ce4f389971ec1cc7958d7cbb91b0c5380",
    "scope": "rc15 source assertions, actual AppDao SQL, and Python models of its documented filters; not Android or live model tests",
    "plan_query": {"default_until_today": default_count, "explicit_future_range": future_count, "limited_first_page": first_page, "extracted_sql": sql},
    "context": {"original_request_still_stored": True, "original_request_in_next_context": False, "retained_turns": sorted({r[1] for r in kept})},
    "completion": {"declared_operation_count": len(declared), "pending_after_one_delete": len(pending), "actual_plans_remaining": remaining},
    "status": "baseline failure mechanisms reproduced; repair not implemented"
}
(Path(__file__).parent / "logical-probes.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
print(json.dumps(result, ensure_ascii=False, indent=2))
