"""CI gate: a green Maven exit with skipped database tests is not database acceptance."""
from pathlib import Path
import xml.etree.ElementTree as ET
import sys

reports = list(Path("target/surefire-reports").glob("TEST-*.xml"))
if not reports:
    raise SystemExit("No test reports found")
totals = dict(tests=0, failures=0, errors=0, skipped=0)
database = []
for path in reports:
    suite = ET.parse(path).getroot()
    for key in totals:
        totals[key] += int(suite.attrib.get(key, "0"))
    if "PostgresIntegrationTest" in path.name:
        database.append(path.name)
        if int(suite.attrib.get("skipped", "0")):
            raise SystemExit(f"Database tests skipped: {path.name}")
if len(database) < 4:
    raise SystemExit(f"Expected runtime, business, memory and RAG database suites; found {database}")
print(totals)
sys.exit(1 if totals["errors"] or totals["failures"] else 0)
