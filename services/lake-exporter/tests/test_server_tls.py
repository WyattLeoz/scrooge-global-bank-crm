import json
import socket
import ssl
import tempfile
import threading
import time
import unittest

from cryptography import x509
from cryptography.hazmat.primitives.asymmetric import ec

from lake_exporter import server


def client_context(maximum=None):
    """Trusts any certificate, as the load balancer does with its targets."""
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE
    if maximum:
        context.maximum_version = maximum
    return context


def get(port, path, context):
    """The status code and JSON body of an HTTPS GET, with the certificate the server showed."""
    with socket.create_connection(("127.0.0.1", port), timeout=10) as raw, \
            context.wrap_socket(raw, server_hostname="localhost") as tls:
        certificate = x509.load_der_x509_certificate(tls.getpeercert(binary_form=True))
        version = tls.version()
        tls.sendall(f"GET {path} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".encode())
        data = b""
        while chunk := tls.recv(65536):
            data += chunk
        head, _, body = data.partition(b"\r\n\r\n")
        return int(head.split()[1]), json.loads(body), version, certificate


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def wait_for(port):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        try:
            socket.create_connection(("127.0.0.1", port), timeout=1).close()
            return
        except OSError:
            time.sleep(0.05)
    raise AssertionError(f"nothing listening on {port}")


class LoadBalancerHttps(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.app = server.App({"LAKE_DIR": tempfile.mkdtemp(), "LAKE_AGENT_AUTH": "local",
                              "LAKE_STATE_DIR": tempfile.mkdtemp()}, None)

    def setUp(self):
        self.https = server.TLSServer(("127.0.0.1", 0), server.handler(self.app), server.tls_context())
        threading.Thread(target=self.https.serve_forever, daemon=True).start()
        self.port = self.https.server_address[1]

    def tearDown(self):
        self.https.shutdown()
        self.https.server_close()

    def test_health_answers_over_tls_with_a_new_ec_certificate(self):
        status, body, version, certificate = get(self.port, "/api/v1/lake/health", client_context())
        self.assertEqual(status, 200)
        self.assertEqual(body["status"], "no data yet")
        self.assertIn(version, {"TLSv1.2", "TLSv1.3"})
        self.assertIsInstance(certificate.public_key().curve, ec.SECP256R1)
        self.assertEqual(certificate.subject.rfc4514_string(), "CN=lake-agent.alb-target")

    def test_tls_1_2_with_a_load_balancer_cipher_works(self):
        # ELBSecurityPolicy-2016-08, used for target connections when the listener is HTTP, tops out at TLS 1.2.
        context = client_context(ssl.TLSVersion.TLSv1_2)
        context.set_ciphers("ECDHE-ECDSA-AES128-GCM-SHA256")
        status, _, version, _ = get(self.port, "/api/v1/lake/health", context)
        self.assertEqual((status, version), (200, "TLSv1.2"))

    def test_nothing_older_than_tls_1_2_is_offered(self):
        self.assertEqual(server.tls_context().minimum_version, ssl.TLSVersion.TLSv1_2)

    def test_each_start_makes_a_different_key(self):
        first = get(self.port, "/api/v1/lake/health", client_context())[3]
        other = server.TLSServer(("127.0.0.1", 0), server.handler(self.app), server.tls_context())
        threading.Thread(target=other.serve_forever, daemon=True).start()
        try:
            second = get(other.server_address[1], "/api/v1/lake/health", client_context())[3]
        finally:
            other.shutdown()
            other.server_close()
        self.assertNotEqual(first.public_key().public_numbers(), second.public_key().public_numbers())

    def test_a_stalled_handshake_does_not_hold_up_other_connections(self):
        with socket.create_connection(("127.0.0.1", self.port), timeout=10):  # connects, never says hello
            started = time.monotonic()
            status, *_ = get(self.port, "/api/v1/lake/health", client_context())
        self.assertEqual(status, 200)
        self.assertLess(time.monotonic() - started, 5)

    def test_plain_http_on_the_tls_port_is_dropped_and_the_port_keeps_working(self):
        with socket.create_connection(("127.0.0.1", self.port), timeout=10) as plain:
            plain.sendall(b"GET /api/v1/lake/health HTTP/1.1\r\nHost: localhost\r\n\r\n")
            try:
                answer = plain.recv(1024)
            except ConnectionResetError:
                answer = b""
            self.assertNotIn(b"200", answer)
        status, *_ = get(self.port, "/api/v1/lake/health", client_context())
        self.assertEqual(status, 200)


class Serve(unittest.TestCase):

    def test_tls_port_adds_https_beside_the_plain_port(self):
        plain, tls = free_port(), free_port()
        env = {"LAKE_DIR": tempfile.mkdtemp(), "LAKE_AGENT_AUTH": "local", "LAKE_STATE_DIR": tempfile.mkdtemp(),
               "PORT": str(plain), "TLS_PORT": str(tls)}
        threading.Thread(target=server.serve, args=(env,), daemon=True).start()
        wait_for(plain)
        wait_for(tls)
        status, body, *_ = get(tls, "/api/v1/lake/health", client_context())
        self.assertEqual((status, body["status"]), (200, "no data yet"))
        with socket.create_connection(("127.0.0.1", plain), timeout=10) as raw:
            raw.sendall(b"GET /api/v1/lake/health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
            self.assertTrue(raw.recv(1024).startswith(b"HTTP/1.0 200"))


if __name__ == "__main__":
    unittest.main()
