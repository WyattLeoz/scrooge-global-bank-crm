import base64
import json
import threading
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from server import Simulator


class SimulatorTest(unittest.TestCase):
    def setUp(self):
        self.server = Simulator(("127.0.0.1", 0), "demo-client", "demo-secret")
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.base = f"http://127.0.0.1:{self.server.server_port}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()

    def request(self, path, headers=None, data=None):
        request = Request(self.base + path, headers=headers or {}, data=data)
        with urlopen(request) as response:
            return response.status, json.load(response)

    def token(self):
        basic = base64.b64encode(b"demo-client:demo-secret").decode("ascii")
        _, payload = self.request("/oauth/token", {"Authorization": "Basic " + basic},
                                  b"grant_type=client_credentials&scope=core-banking%2Ftransactions.read")
        return payload["access_token"]

    def test_authenticated_pages_include_new_invalid_update_and_replay(self):
        token = self.token()
        headers = {"Authorization": "Bearer " + token}
        cursor = None
        pages = []
        while True:
            path = "/transactions/changes?limit=1" + ("&cursor=" + cursor if cursor else "")
            _, page = self.request(path, headers)
            pages.append(page)
            if not page["hasMore"]:
                break
            cursor = page["nextCursor"]
        self.assertEqual(len(pages), 5)
        self.assertEqual(pages[0]["items"][0]["bankTransactionId"], "DEMO-BTX-1")
        self.assertEqual(pages[2]["items"][0]["type"], "TRANSFER")
        self.assertEqual(pages[3]["items"][0]["status"], "COMPLETED")
        self.assertEqual(pages[-1]["items"], [])
        self.assertEqual(self.request("/transactions/changes?limit=1", headers)[1], pages[0])

    def test_rejects_missing_token_and_bad_credentials(self):
        with self.assertRaises(HTTPError) as missing:
            self.request("/transactions/changes?limit=1")
        self.assertEqual(missing.exception.code, 401)
        bad = base64.b64encode(b"demo-client:wrong").decode("ascii")
        with self.assertRaises(HTTPError) as invalid:
            self.request("/oauth/token", {"Authorization": "Basic " + bad},
                         b"grant_type=client_credentials&scope=core-banking%2Ftransactions.read")
        self.assertEqual(invalid.exception.code, 401)


if __name__ == "__main__":
    unittest.main()
