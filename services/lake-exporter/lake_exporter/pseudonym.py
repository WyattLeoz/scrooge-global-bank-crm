"""Stable tokens in place of identifiers, and coarse values in place of personal details.

A token is a keyed hash (HMAC-SHA256) of the identifier, so the same client gets the same token in
every table and every run, and joins still work in the lake. Without the key, which stays in AWS, a
token cannot be turned back into an identifier or recomputed from a guessed one. Anyone holding the
key and the source databases can re-identify a token by hashing the source identifiers.
"""
import hashlib
import hmac
import uuid

TOKEN_HEX = 16


class Pseudonymizer:
    def __init__(self, key):
        if not key or len(key) < 32:
            raise ValueError("LAKE_TOKEN_KEY must be at least 32 characters")
        self._key = key.encode()

    def token(self, kind, value):
        """`client_7f3a…` for a client id. Kinds keep a client and an account with the same id apart."""
        if value is None:
            return None
        text = str(value).strip().lower()
        digest = hmac.new(self._key, f"{kind}:{text}".encode(), hashlib.sha256).hexdigest()
        return f"{kind}_{digest[:TOKEN_HEX]}"

    def client_ref(self, value):
        """A case's client reference is a Client Management id when the case is linked, otherwise typed text."""
        if value is None:
            return None
        try:
            return self.token("client", uuid.UUID(str(value).strip()))
        except ValueError:
            return None


def age_band(birth_date, today):
    """`30-39` rather than a date of birth."""
    if birth_date is None:
        return None
    age = today.year - birth_date.year - ((today.month, today.day) < (birth_date.month, birth_date.day))
    if age < 20:
        return "under 20"
    if age >= 70:
        return "70+"
    low = age // 10 * 10
    return f"{low}-{low + 9}"


def postal_sector(postal_code):
    """The first two digits of a Singapore postal code name a district sector, not an address."""
    if not postal_code or len(postal_code) < 2 or not postal_code[:2].isdigit():
        return None
    return postal_code[:2]


QUASI_IDENTIFIERS = ("postal_sector", "age_band", "gender")


def withhold_small_groups(rows, min_group):
    """Blank a client's postal sector, then age band, then gender, wherever fewer than `min_group` clients
    share the combination, so no combination of the three points to one or a few people (k-anonymity).

    Postal sector goes first because it is the most specific. A row left with all three blank shares
    nothing, so it identifies no one. Returns how many values were withheld.
    """
    withheld = 0
    for field in QUASI_IDENTIFIERS:
        sizes = {}
        for row in rows:
            key = tuple(row[name] for name in QUASI_IDENTIFIERS)
            sizes[key] = sizes.get(key, 0) + 1
        for row in rows:
            if row[field] is not None and sizes[tuple(row[name] for name in QUASI_IDENTIFIERS)] < min_group:
                row[field] = None
                withheld += 1
    return withheld
