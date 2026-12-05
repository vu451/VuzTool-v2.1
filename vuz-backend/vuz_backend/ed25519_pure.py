"""Pure-Python RFC 8032 Ed25519 signing and verification (zero external deps)."""

from __future__ import annotations

import hashlib
import os
from typing import Tuple

_Q = 2**255 - 19
_L = 2**252 + 27742317777372353535851937790883648493


def _inv(x: int) -> int:
    return pow(x, _Q - 2, _Q)


_D = (-121665 * _inv(121666)) % _Q
_I = pow(2, (_Q - 1) // 4, _Q)


def _xrecover(y: int) -> int:
    xx = (y * y - 1) * _inv(_D * y * y + 1)
    x = pow(xx, (_Q + 3) // 8, _Q)
    if (x * x - xx) % _Q != 0:
        x = (x * _I) % _Q
    if x % 2 != 0:
        x = _Q - x
    return x


_BY = (4 * _inv(5)) % _Q
_BX = _xrecover(_BY)
_B = (_BX % _Q, _BY % _Q, 1, (_BX * _BY) % _Q)


def _edwards_add(p: tuple[int, int, int, int], q: tuple[int, int, int, int]) -> tuple[int, int, int, int]:
    x1, y1, z1, t1 = p
    x2, y2, z2, t2 = q
    a = ((y1 - x1) * (y2 - x2)) % _Q
    b = ((y1 + x1) * (y2 + x2)) % _Q
    c = (t1 * 2 * _D * t2) % _Q
    dd = (z1 * 2 * z2) % _Q
    e = (b - a) % _Q
    f = (dd - c) % _Q
    g = (dd + c) % _Q
    h = (b + a) % _Q
    x3 = (e * f) % _Q
    y3 = (g * h) % _Q
    t3 = (e * h) % _Q
    z3 = (f * g) % _Q
    return (x3, y3, z3, t3)


def _scalarmult(p: tuple[int, int, int, int], e: int) -> tuple[int, int, int, int]:
    q = (0, 1, 1, 0)
    while e > 0:
        if e & 1:
            q = _edwards_add(q, p)
        p = _edwards_add(p, p)
        e >>= 1
    return q


def _encodepoint(p: tuple[int, int, int, int]) -> bytes:
    x, y, z, _ = p
    zi = _inv(z)
    xp = (x * zi) % _Q
    yp = (y * zi) % _Q
    bits = bytearray(yp.to_bytes(32, "little"))
    bits[31] |= (xp & 1) << 7
    return bytes(bits)


def _decodepoint(s: bytes) -> tuple[int, int, int, int]:
    if len(s) != 32:
        raise ValueError("Invalid point encoding length")
    y_bytes = bytearray(s)
    sign = (y_bytes[31] >> 7) & 1
    y_bytes[31] &= 0x7F
    y = int.from_bytes(y_bytes, "little")
    if y >= _Q:
        raise ValueError("Point y >= q")
    xx = ((y * y - 1) * _inv(_D * y * y + 1)) % _Q
    x = pow(xx, (_Q + 3) // 8, _Q)
    if (x * x - xx) % _Q != 0:
        x = (x * _I) % _Q
    if (x * x - xx) % _Q != 0:
        raise ValueError("No square root exists")
    if (x & 1) != sign:
        x = _Q - x
    if x == 0 and sign:
        raise ValueError("Invalid zero x with sign bit")
    return (x, y, 1, (x * y) % _Q)


def _scalar_clamp(seed: bytes) -> Tuple[int, bytes]:
    h = hashlib.sha512(seed).digest()
    a_bytes = bytearray(h[:32])
    a_bytes[0] &= 248
    a_bytes[31] &= 127
    a_bytes[31] |= 64
    return int.from_bytes(a_bytes, "little"), h[32:]


_B_POWERS: list[tuple[int, int, int, int]] = []
_KEY_CACHE: dict[bytes, tuple[bytes, int, bytes]] = {}


def _get_b_powers() -> list[tuple[int, int, int, int]]:
    if not _B_POWERS:
        p = _B
        for _ in range(256):
            _B_POWERS.append(p)
            p = _edwards_add(p, p)
    return _B_POWERS


def _scalarmult_base(e: int) -> tuple[int, int, int, int]:
    powers = _get_b_powers()
    q = (0, 1, 1, 0)
    i = 0
    while e > 0 and i < 256:
        if e & 1:
            q = _edwards_add(q, powers[i])
        e >>= 1
        i += 1
    if e > 0:
        p = _edwards_add(powers[-1], powers[-1])
        while e > 0:
            if e & 1:
                q = _edwards_add(q, p)
            p = _edwards_add(p, p)
            e >>= 1
    return q


def generate_keypair(seed: bytes | None = None) -> tuple[bytes, bytes]:
    """Return (seed32, public32)."""
    sk = seed if seed is not None else os.urandom(32)
    if len(sk) != 32:
        raise ValueError("Ed25519 seed must be 32 bytes")
    cached = _KEY_CACHE.get(sk)
    if cached is not None:
        return sk, cached[0]
    a, prefix = _scalar_clamp(sk)
    pk = _encodepoint(_scalarmult_base(a))
    if len(_KEY_CACHE) < 64:
        _KEY_CACHE[sk] = (pk, a, prefix)
    return sk, pk


def public_key_from_seed(seed: bytes) -> bytes:
    return generate_keypair(seed)[1]


def sign(seed: bytes, message: bytes) -> bytes:
    sk, pk = generate_keypair(seed)
    cached = _KEY_CACHE.get(sk)
    if cached is not None:
        _, a, prefix = cached
    else:
        a, prefix = _scalar_clamp(sk)
    r = int.from_bytes(hashlib.sha512(prefix + message).digest(), "little") % _L
    r_point = _encodepoint(_scalarmult_base(r))
    h_ram = int.from_bytes(hashlib.sha512(r_point + pk + message).digest(), "little") % _L
    s = (r + h_ram * a) % _L
    return r_point + s.to_bytes(32, "little")


def verify(public_key: bytes, message: bytes, signature: bytes) -> bool:
    if len(public_key) != 32 or len(signature) != 64:
        return False
    try:
        a_pt = _decodepoint(public_key)
        r_bytes = signature[:32]
        r_pt = _decodepoint(r_bytes)
        s = int.from_bytes(signature[32:], "little")
        if s >= _L:
            return False
        h = int.from_bytes(hashlib.sha512(r_bytes + public_key + message).digest(), "little") % _L
        lhs = _scalarmult(_B, s)
        rhs = _edwards_add(r_pt, _scalarmult(a_pt, h))
        return _encodepoint(lhs) == _encodepoint(rhs)
    except Exception:
        return False
