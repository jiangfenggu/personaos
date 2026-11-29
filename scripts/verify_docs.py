"""Validate current PersonaOS docs without requiring application dependencies.

Checks local links/anchors, documented business routes, migration/table counts,
and the archived snapshot manifest. Historical source links are reported only
with --historical; obsolete references are not silently reclassified as current.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
from urllib.parse import unquote

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / 'docs'
ARCHIVE = DOCS / 'archive' / '2026-10-25'
CURRENT = ['README.md', 'user-guide.md', 'system-design.md', 'project-status.md', 'code-reference.md', 'local-runtime-setup.md']


def prose(text: str) -> str:
    """Ignore fenced examples when locating headings and Markdown links."""
    return re.sub(r'^```[^\n]*\n.*?^```\s*$', '', text, flags=re.M | re.S)


def headings(path: Path) -> set[str]:
    result = set()
    counts: dict[str, int] = {}
    for title in re.findall(r'^#{1,6}\s+(.+?)\s*#*$', prose(path.read_text(encoding='utf-8-sig')), flags=re.M):
        title = re.sub(r'<[^>]+>', '', title).replace('`', '').lower()
        slug = re.sub(r'[^\w\- ]', '', title).replace(' ', '-')
        number = counts.get(slug, 0)
        counts[slug] = number + 1
        result.add(slug if number == 0 else f'{slug}-{number}')
    return result


def check_links(paths: list[Path]) -> list[str]:
    errors = []
    for source in paths:
        text = prose(source.read_text(encoding='utf-8-sig'))
        for match in re.finditer(r'!?\[[^\]\n]*\]\(([^)\n]+)\)', text):
            raw = match[1].strip()
            if re.match(r'^[A-Za-z][A-Za-z0-9+.-]*:', raw):
                continue
            target = raw[1:-1] if raw.startswith('<') and raw.endswith('>') else raw.split(' "')[0]
            relative, _, anchor = unquote(target).partition('#')
            path = (source.parent / relative).resolve() if relative else source
            if not path.exists():
                errors.append(f'{source.relative_to(ROOT)}: missing {target}')
            elif anchor and path.is_file() and path.suffix == '.md' and anchor not in headings(path):
                errors.append(f'{source.relative_to(ROOT)}: missing anchor {target}')
    return errors


def business_routes() -> set[tuple[str, str]]:
    """The repository currently uses one literal base mapping per Controller."""
    result = set()
    for path in (ROOT / 'src/main/java/com/personaos').rglob('*Controller.java'):
        text = path.read_text(encoding='utf-8-sig')
        base = re.search(r'@RequestMapping\("([^"]+)"\)', text)
        if not base:
            continue
        for method, suffix in re.findall(r'@(Get|Post|Put|Patch|Delete)Mapping(?:\("([^"]*)"\))?', text):
            result.add((method.upper(), base[1] + suffix))
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--historical', action='store_true', help='also report obsolete links in historical bodies')
    args = parser.parse_args()
    files = [DOCS / name for name in CURRENT] + [ARCHIVE / 'README.md', ROOT / 'CLAUDE.md'] + list((DOCS / 'learning').glob('*.md')) + [DOCS / 'implementation-progress-2026-11-04.md', DOCS / 'verification-guide.md']
    files.append(ROOT / 'services/wechat-history/README.md')
    files.append(ROOT / 'services/wechat-gateway/README.md')
    files.append(DOCS / 'wechat-ui-automation-principles.md')
    files.append(DOCS / 'console-session-update-2026-11-29.md')
    files += [ROOT / 'README.md', ROOT / 'SECURITY.md', DOCS / 'publication-review-2026-11-29.md', DOCS / 'ci/README.md']
    errors = check_links(files)
    reference = (DOCS / 'code-reference.md').read_text(encoding='utf-8')
    documented = set(re.findall(r'^\| (GET|POST|PATCH|PUT|DELETE) \| `([^`]+)` \|', reference, flags=re.M))
    actual = business_routes()
    errors += [f'Undocumented route: {method} {path}' for method, path in sorted(actual - documented)]
    errors += [f'Documented route missing in code: {method} {path}' for method, path in sorted(documented - actual)]

    migrations = list((ROOT / 'src/main/resources/db/migration').glob('V*__*.sql'))
    versions = {int(re.match(r'V(\d+)__', path.name)[1]) for path in migrations}
    if versions != set(range(1, 33)) or len(migrations) != 32:
        errors.append('Migration inventory differs from documented V1-V32')
    tables = {name.lower() for path in migrations for name in re.findall(
        r'CREATE TABLE\s+(?:IF NOT EXISTS\s+)?(\w+)', path.read_text(encoding='utf-8-sig'), flags=re.I)}
    if len(tables) != 40:
        errors.append(f'Default business table count differs from documented 40: {len(tables)}')

    manifest = json.loads((ARCHIVE / 'manifest.json').read_text(encoding='utf-8'))
    for entry in manifest:
        path = ROOT / entry['archive']
        if not path.is_file():
            errors.append(f'Archive missing: {entry["archive"]}')
        elif hashlib.sha256(path.read_bytes()).hexdigest() != entry['sha256AfterNavigationUpdate']:
            errors.append(f'Archive snapshot changed after consolidation: {entry["archive"]}')
    if len(manifest) != 45:
        errors.append(f'Archive inventory differs from documented 45: {len(manifest)}')
    print(json.dumps({'currentDocuments': len(CURRENT), 'navigationDocumentsChecked': len(files),
                      'businessRoutes': len(actual), 'migrations': len(migrations),
                      'businessTables': len(tables), 'archiveSnapshots': len(manifest),
                      'errors': errors}, ensure_ascii=False, indent=2))
    if args.historical:
        historical = [path for path in DOCS.rglob('*.md') if path not in files]
        warnings = check_links(historical)
        print(json.dumps({'historicalLinkWarnings': len(warnings), 'details': warnings}, ensure_ascii=False, indent=2))
    return 1 if errors else 0


if __name__ == '__main__':
    sys.exit(main())
