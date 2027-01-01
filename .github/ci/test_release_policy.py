import tempfile
import unittest
from pathlib import Path
from release_policy import ASSETS, build_info, release_plan, fingerprint, verify_signature, manifest, verify_previous
from unittest.mock import patch
from subprocess import CompletedProcess
from argparse import Namespace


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
    def test_whole_apk_signature_and_single_certificate(self):
        cert = 'a' * 64
        signer = f'Signer #1 certificate SHA-256 digest: {cert}\n'
        for scheme in ['v2','v3','v3.1']:
            with patch('release_policy.subprocess.run', return_value=CompletedProcess([], 0, stdout=signer + f'Verified using {scheme} scheme (APK Signature Scheme {scheme}): true\n')):
                verify_signature('apksigner','fixture.apk',cert)
        invalid = [signer + 'Verified using v1 scheme (JAR signing): true\n',
                   signer + 'Verified using v3 scheme (APK Signature Scheme v3): false\n',
                   signer + 'Signer #2 certificate SHA-256 digest: ' + cert + '\nVerified using v3 scheme (APK Signature Scheme v3): true\n']
        for output in invalid:
            with patch('release_policy.subprocess.run', return_value=CompletedProcess([],0,stdout=output)), self.assertRaises(ValueError):
                verify_signature('apksigner','fixture.apk',cert)
    def test_previous_metadata_must_match_immutable_tag_commit(self):
        with tempfile.TemporaryDirectory() as d:
            directory = Path(d)
            (directory / 'CallGuard.apk').write_bytes(b'synthetic APK fixture')
            cert = 'a' * 64
            pin = directory / 'pin'; pin.write_text(cert+'\n')
            manifest(d,'0.9.0',15,'b'*40,cert)
            args = Namespace(directory=d,aapt='aapt2',apksigner='apksigner',pin=str(pin),tag='v0.9.0',commit='b'*40,version='0.10.0',code=16)
            with patch('release_policy.apk_info',return_value=('0.9.0',15)), patch('release_policy.verify_signature'):
                verify_previous(args)
                args.commit = 'c'*40
                with self.assertRaises(ValueError): verify_previous(args)
                args.commit = 'b'*40; args.code = 15
                with self.assertRaises(ValueError): verify_previous(args)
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
