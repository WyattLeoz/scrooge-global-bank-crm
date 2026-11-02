"""Singapore NRIC/FIN rules, the same as Client Management's Nric (and its shared test vectors).

A number is normalised by removing whitespace and upper-casing, then must be S, T, F, G or M, seven digits and a check
letter. The check letter is the de-facto algorithm, as SAP note 2572734 documents it (ICA has not published one):
weight the seven digits 2, 7, 6, 5, 4, 3, 2 and add them; add 4 for a T or G prefix and 3 for M; the remainder of
dividing by 11 picks the letter from JZIHGFEDCBA for S and T, XWUTRQPNMLK for F and G, and XWUTRQPNJLK for M.
"""

import re

READ = "READ"
NOT_FOUND = "NOT_FOUND"
INVALID_CHECKSUM = "INVALID_CHECKSUM"

FORMAT = re.compile(r"^[STFGM][0-9]{7}[A-Z]$")
WEIGHTS = (2, 7, 6, 5, 4, 3, 2)
LETTERS = {"S": "JZIHGFEDCBA", "T": "JZIHGFEDCBA", "F": "XWUTRQPNMLK", "G": "XWUTRQPNMLK", "M": "XWUTRQPNJLK"}
OFFSET = {"T": 4, "G": 4, "M": 3}


def normalise(raw):
    return re.sub(r"\s+", "", raw).upper()


def check_letter(number):
    """The check letter for a well-formed prefix and seven digits."""
    prefix = number[0]
    total = sum(weight * int(digit) for weight, digit in zip(WEIGHTS, number[1:8])) + OFFSET.get(prefix, 0)
    return LETTERS[prefix][total % 11]


def validate(raw):
    """(status, number): READ with the normalised number when it is a valid NRIC/FIN; INVALID_CHECKSUM when it has
    the form but the wrong check letter (misread, or not a genuine card); NOT_FOUND for anything else. The number is
    returned only with READ."""
    if not isinstance(raw, str) or not raw.strip():
        return NOT_FOUND, None
    number = normalise(raw)
    if not FORMAT.match(number):
        return NOT_FOUND, None
    if check_letter(number) != number[8]:
        return INVALID_CHECKSUM, None
    return READ, number
