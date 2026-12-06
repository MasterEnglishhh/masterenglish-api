import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch

from ets_target import bind_import_target, validate_target_url


class StagingTargetTests(unittest.TestCase):
    def test_remote_origin_requires_explicit_exact_https_target(self):
        target = "https://staging.example.test"
        self.assertEqual(validate_target_url(target, staging_origin=target), target)
        for url, allowed in [(target, None), ("https://production.example.test", target),
                             ("http://staging.example.test", "http://staging.example.test"),
                             (target + "/api", target), (target + "?x=1", target),
                             ("https://user:password@staging.example.test", target)]:
            with self.subTest(url=url), self.assertRaises(ValueError):
                validate_target_url(url, staging_origin=allowed)

    def test_import_state_never_crosses_origins(self):
        origin = "https://staging.example.test"
        fresh = {"media": {}, "tests": {}}
        bind_import_target(fresh, origin)
        self.assertEqual(fresh["target_origin"], origin)
        bind_import_target(fresh, origin)
        with self.assertRaises(ValueError):
            bind_import_target(fresh, "http://localhost:8080")
        with self.assertRaises(ValueError):
            bind_import_target({"media": {"clip.mp3": {"media_id": "local-id"}}}, origin)
        local = {"tests": {"1": {"set_id": "existing-local-set"}}}
        bind_import_target(local, "http://localhost:8080")

    def test_material_file_reference_uses_destination_media_id(self):
        from import_ets2026 import import_test_payload
        from test_ets2026 import FakeBackendClient

        payload = {"schema_version": 1, "items": [{"materials": [{"media_asset_id": "file:figure.png"}]}]}
        client = FakeBackendClient()
        client.create_import_job = Mock(wraps=client.create_import_job)
        state = {"tests": {}, "media": {"figure.png": {"media_id": "destination-id", "status": "READY"}}}
        import_test_payload(client, 1, payload, "source", state)
        sent = json.loads(client.create_import_job.call_args.args[1])
        self.assertEqual(sent["items"][0]["materials"][0]["media_asset_id"], "destination-id")
        self.assertEqual(payload["items"][0]["materials"][0]["media_asset_id"], "file:figure.png")
        with self.assertRaises(ValueError):
            import_test_payload(client, 1, payload, "source", {"tests": {}, "media": {}})

    def test_media_probe_requires_range_and_cors_and_public_ca(self):
        from verify_ets2026 import LearnerApiClient

        client = LearnerApiClient("http://localhost:8080")
        client.session.get = Mock(return_value=Mock(status_code=302, headers={"Location": "https://media.example.test/file"}))
        headers = {"Access-Control-Allow-Origin": "https://staging.example.test",
                   "Accept-Ranges": "bytes", "Content-Range": "bytes 0-7/8"}
        for status, response_headers in [(200, headers), (206, {}),
                                         (206, {**headers, "Access-Control-Allow-Origin": "https://other.example.test"}),
                                         (206, {**headers, "Content-Range": "bytes 10-17/18"})]:
            with patch("verify_ets2026.requests.get", return_value=Mock(status_code=status, headers=response_headers, content=b"12345678")):
                with self.assertRaises(RuntimeError):
                    client.check_media_playback("/media/id", origin="https://staging.example.test")
        with patch("verify_ets2026.requests.get", return_value=Mock(status_code=206, headers=headers, content=b"12345678")) as fetch:
            result = client.check_media_playback("/media/id", origin="https://staging.example.test")
            self.assertEqual(result["status"], 206)
            self.assertIs(fetch.call_args.kwargs["verify"], True)
        client.session.get.return_value = Mock(status_code=200, headers={})
        with self.assertRaises(RuntimeError):
            client.check_media_playback("/media/id", origin="https://staging.example.test")

    def test_review_cannot_pass_with_empty_or_duplicate_questions(self):
        from verify_ets2026 import assert_complete_review

        complete = {"questions": [{"displayNumber": n} for n in range(1, 201)],
                    "groups": [{"partNumber": 3}] * 13 + [{"partNumber": 4}] * 10}
        assert_complete_review(complete)
        for invalid in [{}, {**complete, "groups": []},
                        {**complete, "questions": [{"displayNumber": 1}] * 200}]:
            with self.assertRaises(RuntimeError):
                assert_complete_review(invalid)

    def test_verifier_uses_learner_without_closing_existing_attempts(self):
        import verify_ets2026

        client = Mock()
        client.list_published_practice_sets.return_value = []
        credentials = {"ADMIN_EMAIL": "admin@example.test", "ADMIN_PASSWORD": "admin-test",
                       "LEARNER_EMAIL": "learner@example.test", "LEARNER_PASSWORD": "learner-test"}
        with TemporaryDirectory() as directory, patch("sys.argv", ["verify", "--tests", "--output", str(Path(directory) / "report.json")]), \
                patch("verify_ets2026._load_accounts_env", return_value=credentials), \
                patch("verify_ets2026.LearnerApiClient", return_value=client), \
                patch.dict("os.environ", {}, clear=True):
            verify_ets2026.main()
        client.login.assert_called_once_with("learner@example.test", "learner-test")
        client.close_open_attempts.assert_not_called()


if __name__ == "__main__":
    unittest.main()
