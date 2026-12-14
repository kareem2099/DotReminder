"""Run only through the demo-project Firebase Auth/Firestore emulators; no real accounts."""
import json
import os
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

PROJECT = "demo-dotreminder-auth"
FIRESTORE = os.environ.get("FIRESTORE_EMULATOR_HOST", "")
AUTH = os.environ.get("FIREBASE_AUTH_EMULATOR_HOST", "")
if FIRESTORE != "127.0.0.1:8087" or AUTH != "127.0.0.1:9097":
    raise SystemExit("Only the isolated local auth-review emulators are allowed")


def request(url, method="GET", body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body).encode()
    try:
        with urlopen(Request(url, data=data, method=method, headers=headers), timeout=15) as response:
            return response.status, json.loads(response.read() or "{}")
    except HTTPError as error:
        return error.code, {}


def user():
    status, account = request(
        f"http://{AUTH}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-api-key",
        "POST", {"returnSecureToken": True})
    if status != 200:
        raise RuntimeError("Could not create emulator-only identity")
    return account["localId"], account["idToken"]


class SessionRulesTest(unittest.TestCase):
    def setUp(self):
        self.uid, self.token = user()
        _, self.other_token = user()
        self.root = f"http://{FIRESTORE}/v1/projects/{PROJECT}/databases/(default)/documents"
        self.path = f"/users/{self.uid}/sessions/test-session"
        self.fields = {"fields": {"deviceName": {"stringValue": "Emulator review"}}}
        status, _ = self.call("PATCH", token=self.token)
        self.assertEqual(200, status, "Owner must be able to create their session")

    def call(self, method="GET", token=None, path=None):
        return request(self.root + (path or self.path), method,
                       self.fields if method == "PATCH" else None, token)

    def test_owner_can_read(self):
        self.assertEqual(200, self.call(token=self.token)[0])

    def test_owner_can_list_sessions(self):
        self.assertEqual(200, self.call(token=self.token, path=f"/users/{self.uid}/sessions")[0])

    def test_owner_can_update(self):
        self.assertEqual(200, self.call("PATCH", token=self.token)[0])

    def test_owner_can_delete(self):
        self.assertEqual(200, self.call("DELETE", token=self.token)[0])

    def test_other_user_cannot_read(self):
        self.assertEqual(403, self.call(token=self.other_token)[0])

    def test_other_user_cannot_list(self):
        self.assertEqual(403, self.call(token=self.other_token, path=f"/users/{self.uid}/sessions")[0])

    def test_other_user_cannot_write(self):
        self.assertEqual(403, self.call("PATCH", token=self.other_token)[0])

    def test_other_user_cannot_delete(self):
        self.assertEqual(403, self.call("DELETE", token=self.other_token)[0])

    def test_signed_out_cannot_read(self):
        self.assertEqual(403, self.call()[0])

    def test_signed_out_cannot_write(self):
        self.assertEqual(403, self.call("PATCH")[0])

    def test_signed_out_cannot_delete(self):
        self.assertEqual(403, self.call("DELETE")[0])

    def test_no_access_to_unrelated_user_subcollections(self):
        self.assertEqual(403, self.call("PATCH", token=self.token, path=f"/users/{self.uid}/private/example")[0])

    def test_owner_cannot_transfer_collection_ownership_on_update(self):
        other_uid, _ = user()
        sample_fields = {
            "reminders": {"userId": {"stringValue": self.uid}, "title": {"stringValue": "Mine"}},
            "categories": {"userId": {"stringValue": self.uid}, "name": {"stringValue": "Work"}},
            "reminder_templates": {"userId": {"stringValue": self.uid}, "name": {"stringValue": "Daily"}, "title": {"stringValue": "Mine"}},
        }
        for collection, fields in sample_fields.items():
            doc_path = f"/{collection}/owned-{self.uid}"
            self.assertEqual(200, request(self.root + doc_path, "PATCH", {"fields": fields}, self.token)[0])
            updated = dict(fields)
            updated["description"] = {"stringValue": "Updated"}
            self.assertEqual(200, request(self.root + doc_path, "PATCH", {"fields": updated}, self.token)[0])
            transfer = dict(fields)
            transfer["userId"] = {"stringValue": other_uid}
            self.assertEqual(403, request(self.root + doc_path, "PATCH", {"fields": transfer}, self.token)[0])
            self.assertEqual(200, request(self.root + doc_path, "DELETE", None, self.token)[0])

    def test_payload_stuffing_and_unknown_fields_are_rejected(self):
        # Oversized session deviceName
        oversized_session = {"fields": {"deviceName": {"stringValue": "x" * 500}}}
        self.assertEqual(403, request(self.root + self.path, "PATCH", oversized_session, self.token)[0])

        # Unknown arbitrary blob field on reminder
        stuffed_reminder = {
            "fields": {
                "userId": {"stringValue": self.uid},
                "title": {"stringValue": "Legit"},
                "evilBlob": {"stringValue": "A" * 50000},
            }
        }
        self.assertEqual(403, request(self.root + f"/reminders/stuffed-{self.uid}", "PATCH", stuffed_reminder, self.token)[0])

        # Oversized reminder description
        huge_desc = {
            "fields": {
                "userId": {"stringValue": self.uid},
                "title": {"stringValue": "Legit"},
                "description": {"stringValue": "D" * 5000},
            }
        }
        self.assertEqual(403, request(self.root + f"/reminders/huge-{self.uid}", "PATCH", huge_desc, self.token)[0])

    def test_spoofed_user_or_session_ids_and_unverified_email_data_access_are_rejected(self):
        # Spoofed id in /users/{uid}
        spoofed_user = {"fields": {"id": {"stringValue": "someone-else"}, "name": {"stringValue": "A"}}}
        self.assertEqual(403, request(self.root + f"/users/{self.uid}", "PATCH", spoofed_user, self.token)[0])

        # Spoofed sessionId in /users/{uid}/sessions/{sessionId}
        spoofed_session = {"fields": {"sessionId": {"stringValue": "wrong-id"}, "deviceName": {"stringValue": "Phone"}}}
        self.assertEqual(403, request(self.root + self.path, "PATCH", spoofed_session, self.token)[0])

        # Unverified email/password user can write own profile/session, but cannot access reminders
        status, email_acc = request(
            f"http://{AUTH}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-api-key",
            "POST",
            {"email": f"unverified-{self.uid}@example.com", "password": "Strong-Password1!", "returnSecureToken": True},
        )
        self.assertEqual(200, status)
        unverified_uid, unverified_token = email_acc["localId"], email_acc["idToken"]
        self.assertEqual(
            200,
            request(
                self.root + f"/users/{unverified_uid}",
                "PATCH",
                {"fields": {"id": {"stringValue": unverified_uid}, "isEmailVerified": {"booleanValue": False}}},
                unverified_token,
            )[0],
        )
        self.assertEqual(
            403,
            request(
                self.root + f"/reminders/blocked-{unverified_uid}",
                "PATCH",
                {"fields": {"userId": {"stringValue": unverified_uid}, "title": {"stringValue": "Blocked"}}},
                unverified_token,
            )[0],
        )

    def test_pro_ad_pass_entitlement_is_read_only_for_owner(self):
        ent_path = f"/users/{self.uid}/entitlements/pro_ad_pass"
        # Owner can read (404 means rules allowed read, doc just doesn't exist yet)
        self.assertIn(request(self.root + ent_path, "GET", None, self.token)[0], (200, 404))
        # Owner cannot forge, modify, or delete their Pro Pass entitlement
        forged = {"fields": {"proUntil": {"timestampValue": "2099-01-01T00:00:00Z"}}}
        self.assertEqual(403, request(self.root + ent_path, "PATCH", forged, self.token)[0])
        self.assertEqual(403, request(self.root + ent_path, "DELETE", None, self.token)[0])
        # Another user cannot read or write it
        self.assertEqual(403, request(self.root + ent_path, "GET", None, self.other_token)[0])
        self.assertEqual(403, request(self.root + ent_path, "PATCH", forged, self.other_token)[0])


if __name__ == "__main__":
    unittest.main(verbosity=2)
