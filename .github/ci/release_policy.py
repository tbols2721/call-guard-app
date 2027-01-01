"""Fail-closed release metadata and APK checks (no secret material)."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path

PACKAGE = 'dev.joseph.callguard'
ASSETS = {'CallGuard.apk', 'CallGuard.apk.sha256', 'release-metadata.json'}
VERSION = re.compile(r'(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)')
HEX = re.compile(r'[0-9a-f]{64}')
SHA = re.compile(r'[0-9a-f]{40}')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def version_tuple(value):
    require(isinstance(value, str) and VERSION.fullmatch(value), 'Invalid version')
    return tuple(map(int, value.split('.')))


def build_info(path):
    data = Path(path).read_text()
    names = re.findall(r"(?m)^\s*versionName\s*=\s*'([^']+)'\s*$", data)
    codes = re.findall(r'(?m)^\s*versionCode\s*=\s*(\d+)\s*$', data)
    require(len(names) == len(codes) == 1, 'Ambiguous Android version')
    version_tuple(names[0])
    code = int(codes[0])
    require(0 < code <= 2100000000, 'Invalid Android version code')
    return names[0], code


def fingerprint(path):
    value = Path(path).read_text().strip()
    require(HEX.fullmatch(value), 'Invalid certificate fingerprint pin')
    return value


def release_plan(version, pages):
    # `gh api --paginate | jq -s` returns a list of pages. A missing/failed API
    # call is a hard error, never interpreted as the first release.
    require(isinstance(pages, list) and pages and all(isinstance(p, list) for p in pages), 'Invalid releases API response')
    releases = []
    seen = set()
    for obj in (x for p in pages for x in p):
        require(isinstance(obj, dict), 'Invalid release object')
        tag = obj.get('tag_name')
        require(isinstance(tag, str) and tag.startswith('v'), 'Unexpected release tag')
        parsed = version_tuple(tag[1:])
        require(tag not in seen, 'Duplicate release tag')
        seen.add(tag)
        require(obj.get('draft') is False and obj.get('prerelease') is False, 'Draft/prerelease needs manual review; no overwrite')
        assets = obj.get('assets')
        require(isinstance(assets, list) and len(assets) == len(ASSETS), 'Unexpected release assets')
        require(all(isinstance(a, dict) and a.get('state') == 'uploaded' and isinstance(a.get('size'), int) and a['size'] > 0 for a in assets), 'Missing release asset upload')
        require({a.get('name') for a in assets} == ASSETS, 'Unexpected release asset names')
        releases.append((parsed, tag))
    if not releases:
        return 'publish', ''
    latest, tag = max(releases)
    current = version_tuple(version)
    require(current >= latest, 'Release version would decrease')
    return ('skip' if current == latest else 'publish'), tag


def apk_info(aapt, apk):
    data = subprocess.run([aapt, 'dump', 'badging', apk], check=True, capture_output=True, text=True).stdout
    matches = re.findall(r"(?m)^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'(?:\s|$)", data)
    require(len(matches) == 1, 'APK identity missing or ambiguous')
    name, code, version = matches[0]
    require(name == PACKAGE, 'APK package mismatch (debug/preview is not release)')
    require(not re.search(r'(?m)^application-debuggable\b', data), 'APK is debuggable')
    return version, int(code)


def verify_signature(apksigner, apk, expected):
    result = subprocess.run([apksigner, 'verify', '--verbose', '--print-certs', apk], check=True, capture_output=True, text=True)
    matches = re.findall(r'(?m)^Signer #(\d+) certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$', result.stdout)
    require(len(matches) == 1 and matches[0][0] == '1', 'APK must have exactly one signer')
    require(matches[0][1].lower() == expected, 'APK signing certificate mismatch')
    # API 29+ can verify v3 instead of v2. Require a successful full APK
    # verification and at least one whole-file signing scheme, not JAR/v1 only.
    require(re.search(r'(?m)^Verified using v(?:2|3(?:\.1)?) scheme .*: true\s*$', result.stdout), 'APK Signature Scheme v2 or v3 required')


def verify_apk(args):
    require(apk_info(args.aapt, args.apk) == (args.version, args.code), 'APK version mismatch')
    if args.unsigned:
        result = subprocess.run([args.apksigner, 'verify', args.apk], capture_output=True)
        require(result.returncode != 0, 'Expected unsigned APK; refusing already-signed input')
    else:
        verify_signature(args.apksigner, args.apk, fingerprint(args.pin))


def digest(path):
    with Path(path).open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def manifest(directory, version, code, commit, cert):
    require(SHA.fullmatch(commit), 'Invalid source commit')
    apk = Path(directory) / 'CallGuard.apk'
    info = {'package': PACKAGE, 'version': version, 'version_code': code,
            'source_commit': commit, 'certificate_sha256': cert, 'apk_sha256': digest(apk)}
    (Path(directory) / 'CallGuard.apk.sha256').write_text(f"{info['apk_sha256']}  CallGuard.apk\n")
    (Path(directory) / 'release-metadata.json').write_text(json.dumps(info, indent=2, sort_keys=True) + '\n')


def verify_previous(args):
    # Check the actual predecessor APK, not only its publisher-supplied metadata.
    previous = Path(args.directory)
    data = json.loads((previous / 'release-metadata.json').read_text())
    require(isinstance(data, dict), 'Invalid previous metadata')
    apk = previous / 'CallGuard.apk'
    version, code = apk_info(args.aapt, str(apk))
    cert = fingerprint(args.pin)
    verify_signature(args.apksigner, str(apk), cert)
    sha = digest(apk)
    require(SHA.fullmatch(args.commit), 'Invalid previous tag commit')
    require(data.get('package') == PACKAGE and data.get('version') == version and
            type(data.get('version_code')) is int and data['version_code'] == code and
            data.get('certificate_sha256') == cert and data.get('apk_sha256') == sha and
            data.get('source_commit') == args.commit, 'Previous release metadata or immutable tag commit mismatch')
    require((previous / 'CallGuard.apk.sha256').read_text() == f'{sha}  CallGuard.apk\n', 'Previous checksum manifest mismatch')
    require(args.tag == 'v' + version, 'Previous tag/version mismatch')
    require(version_tuple(args.version) > version_tuple(version) and args.code > code, 'Version name and code must both increase')


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest='command', required=True)
    p = sub.add_parser('build-info'); p.add_argument('gradle')
    p = sub.add_parser('plan'); p.add_argument('version'); p.add_argument('releases')
    p = sub.add_parser('verify-apk')
    p.add_argument('aapt'); p.add_argument('apksigner'); p.add_argument('apk'); p.add_argument('version'); p.add_argument('code', type=int); p.add_argument('pin'); p.add_argument('--unsigned', action='store_true')
    p = sub.add_parser('manifest'); p.add_argument('directory'); p.add_argument('version'); p.add_argument('code', type=int); p.add_argument('commit'); p.add_argument('pin')
    p = sub.add_parser('previous'); p.add_argument('aapt'); p.add_argument('apksigner'); p.add_argument('directory'); p.add_argument('tag'); p.add_argument('commit'); p.add_argument('version'); p.add_argument('code', type=int); p.add_argument('pin')
    args = parser.parse_args()
    try:
        if args.command == 'build-info':
            version, code = build_info(args.gradle)
            print(f'version={version}\ncode={code}')
        elif args.command == 'plan':
            action, previous = release_plan(args.version, json.loads(Path(args.releases).read_text()))
            print(f'action={action}\nprevious={previous}')
        elif args.command == 'verify-apk': verify_apk(args)
        elif args.command == 'manifest': manifest(args.directory, args.version, args.code, args.commit, fingerprint(args.pin))
        elif args.command == 'previous': verify_previous(args)
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        # No subprocess stdout/stderr or credential environment is logged.
        raise SystemExit(f'Release policy rejected input: {type(exc).__name__}: {str(exc) if isinstance(exc, ValueError) else "tool or file failure"}')


if __name__ == '__main__': main()
