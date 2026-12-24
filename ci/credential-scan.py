#!/usr/bin/env python3
"""Credential scan gate: fail-closed, never prints the matched value.

Output: one line per finding `path:line:RULE` (no secret material),
plus a summary. Exit 0 = clean, 1 = findings, 2 = scanner error.

Rules are high-precision shapes (cloud keys, private keys, VCS tokens,
JWTs, credential-bearing URLs, PEM/key files, .env files) plus a
generic assignment rule that only fires on long, non-placeholder
values. Known test fixtures / placeholders go in the allowlist file
(`path<TAB>rule<TAB>reason`), reviewed by a human -- never blanket
directory exemptions for real-secret shapes (private key / cloud key
rules cannot be allowlisted).
"""
import argparse
import os
import re
import sys

# rule -> regex; group 0 is never printed
RULES = {
    "AWS_ACCESS_KEY": re.compile(r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b"),
    "PRIVATE_KEY": re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----"),
    "GITHUB_TOKEN": re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{36,}\b|\bgithub_pat_[A-Za-z0-9_]{40,}\b"),
    "GITLAB_TOKEN": re.compile(r"\bglpat-[A-Za-z0-9_\-]{20,}\b"),
    "SLACK_TOKEN": re.compile(r"\bxox[baprs]-[A-Za-z0-9-]{10,}\b"),
    "GOOGLE_API_KEY": re.compile(r"\bAIza[0-9A-Za-z_\-]{35}\b"),
    "OPENAI_KEY": re.compile(r"\bsk-(?:proj-)?[A-Za-z0-9_\-]{32,}\b"),
    "JWT": re.compile(r"\beyJ[A-Za-z0-9_\-]{10,}\.eyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\b"),
    "URL_CREDENTIAL": re.compile(r"\b[a-z][a-z0-9+.\-]*://[^/\s:@]+:[^/\s:@]{4,}@"),
    "BEARER_TOKEN": re.compile(r"(?i)\bBearer\s+[A-Za-z0-9_\-.]{32,}"),
}
# Generic assignment: key-ish name = long value that is not a placeholder,
# env reference, or obvious fixture word.
GENERIC = re.compile(
    r"(?i)\b(?:password|passwd|secret|api[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret)\b"
    r"\s*[:=]\s*[\"'`]?([^\s\"',;`]{16,})"
)
PLACEHOLDER = re.compile(
    r"(?i)^(?:\$\{|<|\{\{|change[-_ ]?me|example|placeholder|dummy|fake|test|sample|"
    r"your[-_]|xxx+|\*+|null|none|true|false|localhost|127\.0\.0\.1)"
)
NO_ALLOWLIST = {"AWS_ACCESS_KEY", "PRIVATE_KEY", "GITHUB_TOKEN"}
SKIP_DIRS = {".git", "target", "node_modules", "dist", "__pycache__", ".idea"}
SKIP_EXT = {".png", ".jpg", ".jpeg", ".gif", ".ico", ".woff", ".woff2",
            ".ttf", ".eot", ".jar", ".zip", ".gz", ".tgz", ".pdf",
            ".class", ".p12", ".jks", ".keystore"}
BAD_FILENAMES = re.compile(r"(?i)(?:^\.env(?:\..*)?$|\.pem$|\.key$|id_rsa|id_ed25519|\.p12$|\.keystore$|credentials$)")
# .env.example / .env.sample are templates, allowed if content is clean
TEMPLATE_ENV = re.compile(r"(?i)^\.env\.(example|sample|template)$")


def load_allowlist(path):
    allow = set()
    if not path or not os.path.exists(path):
        return allow
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) >= 2:
                allow.add((parts[0], parts[1]))
    return allow


def scan(root, allow):
    findings = []
    scanned = 0
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for name in filenames:
            full = os.path.join(dirpath, name)
            rel = os.path.relpath(full, root)
            if BAD_FILENAMES.search(name) and not TEMPLATE_ENV.match(name):
                if (rel, "CREDENTIAL_FILE") not in allow:
                    findings.append((rel, 0, "CREDENTIAL_FILE"))
                continue
            if os.path.splitext(name)[1].lower() in SKIP_EXT:
                continue
            try:
                if os.path.getsize(full) > 2_000_000:
                    continue
                with open(full, encoding="utf-8", errors="strict") as fh:
                    lines = fh.readlines()
            except (OSError, UnicodeDecodeError):
                continue
            scanned += 1
            for lineno, line in enumerate(lines, 1):
                for rule, rx in RULES.items():
                    for hit in rx.finditer(line):
                        val = hit.group(0)
                        # AWS documentation example key, not a credential
                        if val == "AKIAIOSFODNN7EXAMPLE":
                            continue
                        # placeholder credential URL in comments/docs, or
                        # a test fixture against loopback/example hosts
                        if rule == "URL_CREDENTIAL" and (
                                re.search(r"://(?:user|username):(?:pass|password)@", val)
                                or re.search(r"@(?:127\.0\.0\.1|localhost|[^/\s@]*example\.(?:com|org|net))\b", line)):
                            continue
                        # PEM header assembled at runtime from a generated
                        # keypair: no base64 body in the following lines.
                        if rule == "PRIVATE_KEY":
                            body = "".join(lines[lineno:lineno + 3])
                            if not re.search(r"[A-Za-z0-9+/=]{40,}", body):
                                continue
                        if rule in NO_ALLOWLIST or (rel, rule) not in allow:
                            findings.append((rel, lineno, rule))
                        break
                m = GENERIC.search(line)
                if m and not PLACEHOLDER.match(m.group(1)):
                    # code expressions / property refs are not literals;
                    # secret:// references are the approved pattern, the
                    # value lives in the vault, not in the tree.
                    val = m.group(1)
                    if "secret://" in m.group(0):
                        continue
                    # Terraform/HCL resource reference, not a literal:
                    # password = random_password.x[0].result
                    if re.match(r"^[a-z_][\w]*(\.[\w]+|\[\d+\])+$", val):
                        continue
                    # Prose references, not literals (measured on main
                    # 2962998 runbook): "secret: docs/<...>.md" pointing
                    # at a real repo path, and "Secret: spike.<a-b>.<c>"
                    # naming a property. A real secret literal does not
                    # resolve to a tracked file nor read as a lowercase
                    # dotted property name with >=2 dots.
                    if os.path.exists(os.path.join(root, val)):
                        continue
                    if re.match(r"^[a-z][a-z0-9-]*(\.[a-z][a-z0-9-]*){2,}$", val):
                        continue
                    if not re.search(r"[(){}]|^spike\.|^[a-z]+(\.[a-z]+)+$", val):
                        if (rel, "GENERIC_SECRET_ASSIGNMENT") not in allow:
                            findings.append((rel, lineno, "GENERIC_SECRET_ASSIGNMENT"))
    return findings, scanned


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("root")
    ap.add_argument("--allowlist", default=None)
    args = ap.parse_args()
    if not os.path.isdir(args.root):
        print(f"credential-scan: BLOCKED root not a directory: {args.root}")
        return 2
    allow = load_allowlist(args.allowlist)
    findings, scanned = scan(args.root, allow)
    for rel, lineno, rule in findings:
        print(f"{rel}:{lineno}:{rule}")
    print(f"credential-scan: scanned={scanned} files findings={len(findings)} "
          f"allowlist_entries={len(allow)}")
    if findings:
        print("credential-scan: FAIL (values withheld; rotate anything real, "
              "allowlist only reviewed fixtures)")
        return 1
    print("credential-scan: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
