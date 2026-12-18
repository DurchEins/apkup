#!/usr/bin/env bash
set -euo pipefail

# Verifies that a minified release APK retains all R8-kept com.android.apksig
# ASN.1 reflection classes, annotations, and constructors, has no R8 missing-rule
# warnings for com.android.apksig, and passes apksigner verification.
#
# Usage:
#   bash scripts/verify_release_apksig_r8.sh [path/to/app-release.apk] [optional/build.log]

APK_PATH="${1:-app/build/outputs/apk/release/app-release.apk}"
BUILD_LOG="${2:-}"
MISSING_RULES_FILE="app/build/outputs/mapping/release/missing_rules.txt"

if [ ! -f "$APK_PATH" ]; then
  echo "ERROR: Release APK not found at '$APK_PATH'" >&2
  exit 1
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_ROOT" ]; then
  echo "ERROR: ANDROID_HOME / ANDROID_SDK_ROOT is not set." >&2
  exit 1
fi

DEXDUMP_BIN="$(find "$SDK_ROOT/build-tools" -name dexdump 2>/dev/null | sort -V | tail -n 1 || true)"
if [ -z "$DEXDUMP_BIN" ] || [ ! -x "$DEXDUMP_BIN" ]; then
  echo "ERROR: dexdump binary not found under '$SDK_ROOT/build-tools'." >&2
  exit 1
fi

APKSIGNER_BIN="$(find "$SDK_ROOT/build-tools" -name apksigner 2>/dev/null | sort -V | tail -n 1 || true)"
if [ -z "$APKSIGNER_BIN" ] || [ ! -x "$APKSIGNER_BIN" ]; then
  echo "ERROR: apksigner binary not found under '$SDK_ROOT/build-tools'." >&2
  exit 1
fi

echo "==> Checking R8 warnings / missing rules for com.android.apksig..."
if [ -f "$MISSING_RULES_FILE" ] && grep -q "com\.android\.apksig" "$MISSING_RULES_FILE"; then
  echo "ERROR: Found com.android.apksig entries in $MISSING_RULES_FILE:" >&2
  grep "com\.android\.apksig" "$MISSING_RULES_FILE" >&2
  exit 1
fi

if [ -n "$BUILD_LOG" ] && [ -f "$BUILD_LOG" ]; then
  if grep -iE "(warning|missing class|r8).*com\.android\.apksig" "$BUILD_LOG"; then
    echo "ERROR: Found R8 warning referencing com.android.apksig in $BUILD_LOG" >&2
    exit 1
  fi
fi

echo "==> Inspecting minified DEX in $APK_PATH via $DEXDUMP_BIN..."
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

unzip -q -o "$APK_PATH" 'classes*.dex' -d "$TMP_DIR"
DEX_FILES=("$TMP_DIR"/classes*.dex)
if [ "${#DEX_FILES[@]}" -eq 0 ] || [ ! -f "${DEX_FILES[0]}" ]; then
  echo "ERROR: No classes*.dex found inside $APK_PATH" >&2
  exit 1
fi

DEX_DUMP_FILE="$TMP_DIR/dexdump.txt"
"$DEXDUMP_BIN" -a -l plain "${DEX_FILES[@]}" > "$DEX_DUMP_FILE"

REQUIRED_CLASSES=(
  "Lcom/android/apksig/ApkVerifier;"
  "Lcom/android/apksig/SigningCertificateLineage;"
  "Lcom/android/apksig/internal/asn1/Asn1Class;"
  "Lcom/android/apksig/internal/asn1/Asn1Field;"
  "Lcom/android/apksig/internal/asn1/Asn1BerParser;"
  "Lcom/android/apksig/internal/asn1/Asn1DerEncoder;"
  "Lcom/android/apksig/internal/x509/SubjectPublicKeyInfo;"
  "Lcom/android/apksig/internal/x509/Certificate;"
  "Lcom/android/apksig/internal/pkcs7/ContentInfo;"
  "Lcom/android/apksig/internal/pkcs7/SignedData;"
)

for cls in "${REQUIRED_CLASSES[@]}"; do
  if ! grep -Fq "Class descriptor  : '$cls'" "$DEX_DUMP_FILE"; then
    echo "ERROR: Required apksig class missing or obfuscated in release DEX: $cls" >&2
    exit 1
  fi
done

# Verify SubjectPublicKeyInfo and SignedData keep their <init> constructor and @Asn1Class / @Asn1Field annotations
python3 - "$DEX_DUMP_FILE" <<'PYEOF'
import re
import sys

dump_path = sys.argv[1]
text = open(dump_path, encoding="utf-8", errors="replace").read()

# dexdump -a emits "Class #N annotations:\n..." immediately before "Class #N            -\n  Class descriptor  : '...'"
# Iterate sequentially so multi-dex files (which each reset Class #0, #1, ...) never collide.
sections = re.split(r"(?=^Class #\d+)", text, flags=re.MULTILINE)
body_by_desc = {}
ann_by_desc = {}
pending_ann_idx = None
pending_ann_text = ""

for sec in sections:
    m_ann = re.match(r"^Class #(\d+) annotations:\n", sec)
    if m_ann:
        pending_ann_idx = m_ann.group(1)
        pending_ann_text = sec
        continue
    m_cls = re.match(r"^Class #(\d+)\s+-\n\s+Class descriptor\s+:\s+'([^']+)'", sec)
    if m_cls:
        idx, desc = m_cls.group(1), m_cls.group(2)
        body_by_desc[desc] = sec
        ann_by_desc[desc] = pending_ann_text if pending_ann_idx == idx else ""
        pending_ann_idx = None
        pending_ann_text = ""

for desc in (
    "Lcom/android/apksig/internal/x509/SubjectPublicKeyInfo;",
    "Lcom/android/apksig/internal/pkcs7/SignedData;",
    "Lcom/android/apksig/internal/apk/v1/V1SchemeVerifier$ObjectIdentifierChoice;",
):
    body = body_by_desc.get(desc)
    if not body:
        raise SystemExit(f"ERROR: Could not locate class block for {desc}")
    ann = ann_by_desc.get(desc, "")
    if not re.search(r"name\s+:\s+'<init>'", body):
        raise SystemExit(f"ERROR: Constructor <init> was stripped from {desc}")
    if "VISIBILITY_RUNTIME Lcom/android/apksig/internal/asn1/Asn1Class;" not in ann:
        raise SystemExit(f"ERROR: @Asn1Class runtime annotation was stripped from {desc}")
    if "VISIBILITY_RUNTIME Lcom/android/apksig/internal/asn1/Asn1Field;" not in ann:
        raise SystemExit(f"ERROR: @Asn1Field runtime annotation was stripped from {desc}")

print("Verified <init>, @Asn1Class, and @Asn1Field runtime annotations in SubjectPublicKeyInfo, SignedData, and V1SchemeVerifier$ObjectIdentifierChoice.")
PYEOF

echo "==> Running apksigner signature verification smoke test on $APK_PATH..."
"$APKSIGNER_BIN" verify --verbose "$APK_PATH"

echo "OK: Minified release APK passed all apksig R8 keep-rule and signature checks."
