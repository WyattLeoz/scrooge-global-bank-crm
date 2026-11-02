import json
import unittest
from pathlib import Path

from reader import nric

# The vectors Client Management's Java tests and the frontend's tests also use, so all three agree.
VECTORS = json.loads((Path(__file__).resolve().parents[3] / "services" / "client-management" / "src" / "test"
                      / "resources" / "nric-vectors.json").read_text())


class NricTest(unittest.TestCase):

    def test_the_shared_vectors_validate_to_their_normalised_number(self):
        for vector in VECTORS["vectors"]:
            with self.subTest(vector["input"]):
                self.assertEqual(nric.validate(vector["input"]), (nric.READ, vector["nric"]))

    def test_the_shared_invalid_values_are_not_read(self):
        for value in VECTORS["invalid"]:
            with self.subTest(value):
                status, number = nric.validate(value)
                self.assertNotEqual(status, nric.READ)
                self.assertIsNone(number)

    def test_a_wrong_check_letter_is_told_apart_from_no_number(self):
        self.assertEqual(nric.validate("S1234567A"), (nric.INVALID_CHECKSUM, None))
        self.assertEqual(nric.validate("S123456D"), (nric.NOT_FOUND, None))
        self.assertEqual(nric.validate("E1234567D"), (nric.NOT_FOUND, None), "a passport-style number is not an NRIC")
        self.assertEqual(nric.validate(None), (nric.NOT_FOUND, None))
        self.assertEqual(nric.validate("   "), (nric.NOT_FOUND, None))

    def test_the_m_series_differs_from_f_and_g_only_at_remainder_eight(self):
        # Computed with the tables in the module docstring (SAP note 2572734): r = 8 is J for M, M for F/G.
        self.assertEqual(nric.check_letter("M0001000"), "J")
        self.assertEqual(nric.check_letter("F0000004"), "M")
        self.assertEqual(nric.check_letter("M0000005"), "U")
        self.assertEqual(nric.check_letter("F0000001"), "U")


if __name__ == "__main__":
    unittest.main()
