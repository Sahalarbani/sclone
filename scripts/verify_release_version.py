#!/usr/bin/env python3
"""Guard versi release (audit v0.5.3 T3): asset rilis tidak boleh
tertimpa diam-diam.

Aturan keputusan (fungsi murni `decide`, diuji --self-test):
- Versi yang dibangun lebih rendah dari rilis Gecko tertinggi yang
  sudah terbit -> GAGAL (downgrade / lupa naikkan versi).
- Versi sama dengan rilis tertinggi tetapi tag menunjuk commit lain
  -> GAGAL (binary berbeda akan menimpa asset nama sama; ini pola
  lama --clobber yang dilarang).
- Versi sama dan tag menunjuk commit yang sama -> OK, run ulang
  commit yang sama (publish idempotent: asset sama persis dilewati,
  asset berbeda tetap GAGAL di langkah publish).
- Versi lebih tinggi dari semua rilis -> OK.
- Belum ada rilis -> OK.

Mode CI: baca daftar rilis + sha tag lewat `gh api` (GH_TOKEN dari
workflow). Mode lokal: --self-test menjalankan kasus keputusan +
memastikan workflow tidak mengandung --clobber.
"""
import argparse
import json
import pathlib
import re
import subprocess
import sys

TAG_RE = re.compile(r"^v(\d+)\.(\d+)\.(\d+)-gecko$")
root = pathlib.Path(__file__).resolve().parent.parent


def parse_version(text):
    match = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", text.strip())
    if not match:
        return None
    return tuple(int(g) for g in match.groups())


def decide(current_version, current_sha, releases, tag_sha):
    """releases: list tag string rilis yang sudah ada.
    tag_sha: sha commit yang ditunjuk tag versi saat ini, atau None.
    Return (ok: bool, alasan: str)."""
    current = parse_version(current_version)
    if current is None:
        return False, f"versi tidak terbaca: {current_version!r}"
    existing = []
    for tag in releases:
        match = TAG_RE.match(tag or "")
        if match:
            existing.append(tuple(int(g) for g in match.groups()))
    if not existing:
        return True, "belum ada rilis Gecko, versi pertama bebas"
    highest = max(existing)
    if current < highest:
        return False, (
            f"versi {current_version} lebih rendah dari rilis "
            f"tertinggi {'.'.join(map(str, highest))}; naikkan versi "
            "di app/build.gradle.kts sebelum push"
        )
    if current == highest:
        if tag_sha is None:
            return False, (
                f"tag v{current_version}-gecko ada di daftar rilis "
                "tetapi sha tag tidak terbaca; berhenti demi keamanan"
            )
        if tag_sha != current_sha:
            return False, (
                f"versi {current_version} sudah dirilis dari commit "
                f"{tag_sha[:7]}, commit ini {current_sha[:7]} berbeda; "
                "naikkan versi, asset rilis lama tidak boleh ditimpa"
            )
        return True, (
            f"run ulang commit yang sama untuk v{current_version}-gecko; "
            "publish harus idempotent (asset sama persis dilewati)"
        )
    return True, f"versi {current_version} naik dari rilis tertinggi"


def asset_decide(existing_digest, local_sha256):
    """Keputusan publish bila release+asset sudah ada.
    Return (ok, aksi): aksi 'skip' asset sama persis, 'fail' beda."""
    if not existing_digest:
        return False, "fail"
    digest = existing_digest.removeprefix("sha256:").lower()
    if digest == local_sha256.lower():
        return True, "skip"
    return False, "fail"


def self_test():
    cases = [
        # (versi, sha, rilis ada, sha tag, harus_ok, label)
        ("0.5.4", "aaa", [], None, True, "rilis pertama"),
        ("0.5.4", "aaa", ["v0.5.3-gecko"], None, True, "versi naik"),
        ("0.5.3", "bbb", ["v0.5.3-gecko"], "aaa", False,
         "pola lama: versi sama commit beda (dulu --clobber)"),
        ("0.5.3", "aaa", ["v0.5.3-gecko"], "aaa", True,
         "run ulang commit sama"),
        ("0.5.2", "bbb", ["v0.5.3-gecko"], None, False, "downgrade"),
        ("0.5.4", "bbb", ["v0.5.3-gecko", "v0.5.4-gecko"], "aaa",
         False, "versi tertinggi sama commit beda"),
        ("0.6.0", "bbb", ["v0.5.3-gecko", "bukan-tag"], None, True,
         "tag asing diabaikan"),
        ("rusak", "bbb", [], None, False, "versi rusak"),
    ]
    failures = []
    for version, sha, releases, tag_sha, want_ok, label in cases:
        ok, reason = decide(version, sha, releases, tag_sha)
        status = "OK " if ok == want_ok else "GAGAL"
        print(f"self-test [{status}] {label}: ok={ok} ({reason})")
        if ok != want_ok:
            failures.append(label)
    asset_cases = [
        ("sha256:abc", "abc", True, "asset sama persis dilewati"),
        ("sha256:abc", "def", False, "asset beda ditolak"),
        (None, "abc", False, "digest hilang ditolak"),
        ("", "abc", False, "digest kosong ditolak"),
    ]
    for digest, local, want_ok, label in asset_cases:
        ok, action = asset_decide(digest, local)
        status = "OK " if ok == want_ok else "GAGAL"
        print(f"self-test [{status}] {label}: ok={ok} aksi={action}")
        if ok != want_ok:
            failures.append(label)
    workflow = (root / ".github/workflows/build.yml").read_text()
    if "--clobber" in workflow:
        print("self-test [GAGAL] workflow masih mengandung --clobber")
        failures.append("workflow --clobber")
    else:
        print("self-test [OK ] workflow tanpa --clobber")
    if failures:
        print("VERIFY RELEASE VERSION SELF-TEST GAGAL:", failures)
        return 1
    print("verify_release_version self-test OK")
    return 0


def gh_api(path):
    result = subprocess.run(
        ["gh", "api", path],
        capture_output=True, text=True, timeout=60,
    )
    if result.returncode != 0:
        raise RuntimeError(
            f"gh api {path} gagal: {result.stderr.strip()[:300]}"
        )
    return json.loads(result.stdout) if result.stdout.strip() else None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--version")
    parser.add_argument("--sha")
    parser.add_argument("--repo", help="owner/repo, default env repo CI")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if not args.version or not args.sha or not args.repo:
        parser.error("--version, --sha, dan --repo wajib di mode CI")
    releases = gh_api(f"repos/{args.repo}/releases?per_page=100") or []
    tags = [r.get("tag_name", "") for r in releases]
    tag = f"v{args.version}-gecko"
    tag_sha = None
    if tag in tags:
        ref = gh_api(f"repos/{args.repo}/git/ref/tags/{tag}")
        obj = (ref or {}).get("object", {})
        if obj.get("type") == "tag":
            # Annotated tag: deref ke commit yang ditunjuk.
            tag_obj = gh_api(
                f"repos/{args.repo}/git/tags/{obj.get('sha')}"
            )
            tag_sha = (tag_obj or {}).get("object", {}).get("sha")
        else:
            tag_sha = obj.get("sha")
    ok, reason = decide(args.version, args.sha, tags, tag_sha)
    print(f"verify_release_version: versi={args.version} "
          f"sha={args.sha[:7]} rilis={tags} -> {reason}")
    if not ok:
        print(f"::error::Guard versi release: {reason}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
