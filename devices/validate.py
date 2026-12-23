#!/usr/bin/env python3
"""Validate community device compatibility entries under devices/ (stdlib only)."""
import argparse
import json
import pathlib
import re
import sys

ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{1,63}$")
HEX_RE = re.compile(r"^0x[0-9a-fA-F]+$")
FORBIDDEN_EXTS = {".bin", ".img", ".pac", ".zip", ".tar", ".gz"}
VALID_STORAGE = {"eMMC", "UFS", "NAND", "unknown"}
VALID_TRANSPORTS = {
    "no-root-apk",
    "root-apk",
    "no-root-cli",
    "root-cli",
    "linux-cli",
}
VALID_OPS = {
    "ping",
    "parts",
    "dump",
    "flash",
    "set-active",
    "misc-reboot",
    "repartition",
    "unlock",
    "kick",
    "nand-id",
}
REQUIRED_KEYS = {
    "id",
    "soc",
    "brand",
    "models",
    "storage",
    "loader_pack",
    "fdl1_addr",
    "fdl2_addr",
    "exec_addr",
    "transports_tested",
    "ops_tested",
    "notes",
    "contributors",
}


def validate_dir(devices_dir: pathlib.Path) -> tuple[list[dict], list[str]]:
    errors: list[str] = []
    entries: list[dict] = []
    seen_ids: set[str] = set()

    for p in sorted(devices_dir.rglob("*")):
        if p.is_file() and p.suffix.lower() in FORBIDDEN_EXTS:
            errors.append(f"{p.name}: forbidden binary/archive blob in devices/")

    json_files = sorted(
        p for p in devices_dir.glob("*.json") if p.name != "_template.json"
    )
    if not json_files:
        errors.append("no device JSON entries found in devices/")
        return entries, errors

    for path in json_files:
        label = path.name
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except Exception as exc:
            errors.append(f"{label}: invalid JSON ({exc})")
            continue
        if not isinstance(data, dict):
            errors.append(f"{label}: top-level JSON must be an object")
            continue

        missing = sorted(REQUIRED_KEYS - set(data.keys()))
        if missing:
            errors.append(f"{label}: missing keys: {', '.join(missing)}")
            continue

        dev_id = data["id"]
        if not isinstance(dev_id, str) or not ID_RE.match(dev_id):
            errors.append(f"{label}: invalid id {dev_id!r}")
        elif dev_id != path.stem:
            errors.append(f"{label}: id {dev_id!r} must match filename stem {path.stem!r}")
        elif dev_id in seen_ids:
            errors.append(f"{label}: duplicate id {dev_id!r}")
        else:
            seen_ids.add(dev_id)

        for str_key in ("soc", "brand", "loader_pack", "notes"):
            if not isinstance(data[str_key], str) or (
                str_key != "notes" and not data[str_key].strip()
            ):
                errors.append(f"{label}: {str_key} must be a non-empty string")

        if data["storage"] not in VALID_STORAGE:
            errors.append(f"{label}: storage {data['storage']!r} not in {sorted(VALID_STORAGE)}")

        for addr_key in ("fdl1_addr", "fdl2_addr"):
            v = data[addr_key]
            if not isinstance(v, str) or not HEX_RE.match(v):
                errors.append(f"{label}: {addr_key} must be hex (0x...), got {v!r}")

        ea = data["exec_addr"]
        if ea is not None and (not isinstance(ea, str) or not HEX_RE.match(ea)):
            errors.append(f"{label}: exec_addr must be hex (0x...) or null, got {ea!r}")

        for list_key in ("models", "contributors"):
            val = data[list_key]
            if not isinstance(val, list) or not val or not all(isinstance(x, str) and x.strip() for x in val):
                errors.append(f"{label}: {list_key} must be a non-empty list of strings")

        transports = data["transports_tested"]
        if not isinstance(transports, list) or not transports:
            errors.append(f"{label}: transports_tested must be a non-empty list")
        else:
            bad = [x for x in transports if x not in VALID_TRANSPORTS]
            if bad:
                errors.append(f"{label}: invalid transports_tested: {bad}")

        ops = data["ops_tested"]
        if not isinstance(ops, list) or not ops:
            errors.append(f"{label}: ops_tested must be a non-empty list")
        else:
            bad = [x for x in ops if x not in VALID_OPS]
            if bad:
                errors.append(f"{label}: invalid ops_tested: {bad}")

        entries.append(data)

    return entries, errors


def print_summary(entries: list[dict]) -> None:
    print("| ID | SoC | Brand | Storage | Loader Pack | FDL1 / FDL2 / Exec | Transports | Ops |")
    print("| --- | --- | --- | --- | --- | --- | --- | --- |")
    for e in entries:
        exec_str = e["exec_addr"] if e["exec_addr"] else "-"
        tr = ", ".join(e["transports_tested"])
        ops = ", ".join(e["ops_tested"])
        print(
            f"| `{e['id']}` | `{e['soc']}` | {e['brand']} | {e['storage']} | "
            f"`{e['loader_pack']}` | `{e['fdl1_addr']}` / `{e['fdl2_addr']}` / `{exec_str}` | {tr} | {ops} |"
        )


def main() -> int:
    ap = argparse.ArgumentParser(description="Validate devices/*.json compatibility entries.")
    ap.add_argument("--summary", action="store_true", help="Print Markdown table summary")
    args = ap.parse_args()

    devices_dir = pathlib.Path(__file__).resolve().parent
    entries, errors = validate_dir(devices_dir)
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    if args.summary:
        print_summary(entries)
    print(f"devices/ validate: OK ({len(entries)} entries)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
