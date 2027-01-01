import tempfile
import unittest
from pathlib import Path
from release_policy import ASSETS, build_info, release_plan, fingerprint


def release(tag):
    return {'tag_name': tag, 'draft': False, 'prerelease': False,
            'assets': [{'name': s, 'state': 'uploaded', 'size': 10} for s in ASSETS]}


class ReleasePolicyTests(unittest.TestCase):
    def test_first_release(self): self.assertEqual(release_plan('0.9.0', [[]]), ('publish', ''))
    def test_same_version(self): self.assertEqual(release_plan('0.9.0', [[release('v0.9.0')]]), ('skip', 'v0.9.0'))
    def test_pagination_newer(self): self.assertEqual(release_plan('0.10.0', [[release('v0.8.0')], [release('v0.9.0')]]), ('publish', 'v0.9.0'))
    def test_decrease(self):
        with self.assertRaises(ValueError): release_plan('0.8.0', [[release('v0.9.0')]])
    def test_rejects_noncanonical_or_incomplete(self):
        cases = [[], {}, None, [[release('arbitrary')]], [[release('v0.09.0')]],
                 [[dict(release('v0.9.0'), draft=True)]], [[dict(release('v0.9.0'), prerelease=True)]],
                 [[dict(release('v0.9.0'), assets=[])]], [[release('v0.9.0'), release('v0.9.0')]]]
        for case in cases:
            with self.subTest(case=case), self.assertRaises(ValueError): release_plan('1.0.0', case)
    def test_version_and_fingerprint_strict(self):
        version, code = build_info('app/build.gradle')
        self.assertRegex(version, r'^\d+\.\d+\.\d+$')
        self.assertGreater(code, 0)
        self.assertRegex(fingerprint('release/signing-cert.sha256'), r'^[0-9a-f]{64}$')
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'pin'; p.write_text('invalid')
            with self.assertRaises(ValueError): fingerprint(p)
            p.write_text("versionName = '0.9.0'\nversionName = '1.0.0'\nversionCode = 15\n")
            with self.assertRaises(ValueError): build_info(p)


if __name__ == '__main__': unittest.main()
