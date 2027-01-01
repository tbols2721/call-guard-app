import importlib.util
import json
import pathlib
import shutil
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location('release_history', ROOT/'scripts/release-history.py')
history = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(history)


class HistoryTest(unittest.TestCase):
    def test_real_history_and_views(self):
        doc = history.load(ROOT)
        history.check(ROOT, doc)
        android = doc['android'][0]['version']
        notes = history.release_notes(doc, android)
        self.assertIn("What's new", notes)
        self.assertIn(doc['android'][0]['changes'][0], notes)
        self.assertIn(doc['ios_limit'], notes)
        for changes in doc['android'][1:]:
            self.assertNotIn(changes['changes'][0], notes)
        with self.assertRaises(ValueError):
            history.release_notes(doc, doc['android'][1]['version'])

    def test_fail_closed(self):
        originals = ['release/history.json', 'app/build.gradle', 'ios/App/Info.plist',
                     'ios/CallDirectory/Info.plist', 'ios/MessageFilter/Info.plist']
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for name in originals:
                (root/name).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT/name, root/name)
            original = history.load(root)
            variants = [
                lambda d: d['android'][0].update(build=True),
                lambda d: d['android'][1].update(version=d['android'][0]['version']),
                lambda d: d['ios'][0]['changes'].append('Control\x1b[0m'),
                lambda d: d['ios'][0]['changes'].append('<b>HTML</b>'),
            ]
            for change in variants:
                doc = json.loads(json.dumps(original)); change(doc)
                (root/'release/history.json').write_text(json.dumps(doc))
                with self.assertRaises(ValueError):
                    history.load(root)
            shutil.copyfile(ROOT/'release/history.json', root/'release/history.json')
            path = root/'ios/MessageFilter/Info.plist'
            path.write_text(path.read_text().replace('<string>0.3.0</string>', '<string>0.1.0</string>'))
            with self.assertRaises(ValueError):
                history.load(root)
            shutil.copyfile(ROOT/'ios/MessageFilter/Info.plist', path)
            path = root/'app/build.gradle'
            path.write_text(path.read_text().replace('versionCode = 17', 'versionCode = 1'))
            with self.assertRaises(ValueError):
                history.load(root)

    def test_all_note_fields_reject_active_text(self):
        original = history.load(ROOT)
        invalid = [
            "[link](https://example.test)", "Image ![x](https://example.test)",
            "Use **bold**", "Use _italic_", "Use ~~strike~~", "Ping @someone",
            "Visit HTTPS://example.test", "Visit WWW.example.test",
            "Visit example.test", "Run javascript://example.test", "Try mailto:person",
            "Leading # heading", "Hidden\x1f", "Delete\x7f", "Hidden\u202e",
            "New\nline", "Tab\ttext", "- list", "1. item at top",
        ]
        for text in invalid:
            with self.subTest(text=repr(text)):
                with self.assertRaises(ValueError):
                    history.line(text)
        for text in ["What's new, version 0.11.0 (build 17).",
                     "SMS/MMS & calls: local-first!", "Use +1 for country code."]:
            history.line(text)
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for name in ['release/history.json', 'app/build.gradle', 'ios/App/Info.plist',
                         'ios/CallDirectory/Info.plist', 'ios/MessageFilter/Info.plist']:
                (root/name).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT/name, root/name)
            for field in ['android', 'ios', 'android_limit', 'ios_limit']:
                for text in invalid:
                    doc = json.loads(json.dumps(original))
                    if field.endswith('_limit'):
                        doc[field] = text
                    else:
                        doc[field][0]['changes'][0] = text
                    (root/'release/history.json').write_text(json.dumps(doc))
                    with self.subTest(field=field, text=repr(text)):
                        with self.assertRaises(ValueError):
                            history.load(root)

    def test_generated_drift(self):
        doc = history.load(ROOT)
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for relative in history.outputs(doc):
                (root/relative).parent.mkdir(parents=True, exist_ok=True)
            history.check(root, doc, write=True)
            history.check(root, doc)
            path = root/'CHANGELOG.md'
            path.write_text('Different text')
            with self.assertRaises(ValueError):
                history.check(root, doc)
