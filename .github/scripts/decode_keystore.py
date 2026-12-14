import base64
import os
import re
import sys


def main() -> int:
    raw = os.environ.get("RELEASE_KEYSTORE_BASE64") or os.environ.get("KEYSTORE_BASE64") or ""
    cleaned = re.sub(r"\s+", "", raw).strip("\"'`")
    cleaned = cleaned.replace("-", "+").replace("_", "/")

    if not cleaned:
        print("::error::RELEASE_KEYSTORE_BASE64 / KEYSTORE_BASE64 secret is empty after trimming whitespace.")
        return 1

    bad_chars = re.findall(r"[^A-Za-z0-9+/=]", cleaned)
    if bad_chars:
        sample = "".join(bad_chars[:8])
        print(
            f"::error::Release keystore base64 contains invalid characters (sample: {sample}). "
            "Paste ONLY the base64 output of my-upload-key.jks."
        )
        return 1

    pad = (-len(cleaned)) % 4
    if pad:
        cleaned += "=" * pad

    try:
        data = base64.b64decode(cleaned, validate=True)
    except Exception as exc:
        print(
            f"::error::KEYSTORE_BASE64 decode failed ({exc}). "
            f"Copy the full keystore.b64.txt without truncation (length={len(cleaned)})."
        )
        return 1

    if len(data) < 256:
        print(
            f"::error::Decoded my-upload-key.jks is too small ({len(data)} bytes) to be a valid keystore."
        )
        return 1

    with open("my-upload-key.jks", "wb") as fh:
        fh.write(data)

    print(f"Decoded my-upload-key.jks ({len(data)} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
