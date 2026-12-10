#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
output=${1:?Supply an output directory for screenshots and logs}
mkdir -p "$output"
output=$(cd "$output" && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/stethoscore-medgemma.XXXXXXXX")
diagnostics="${RUNNER_TEMP:-$work}/stethoscore-medgemma-diagnostics"
mkdir -p "$diagnostics"

medgemma2_file=${MEDGEMMA2_GGUF_FILE:-medgemma-2-E4B-it-UD-IQ3_XXS.gguf}
medgemma2_url=${MEDGEMMA2_GGUF_URL:-"https://huggingface.co/unsloth/medgemma-2-E4B-it-GGUF/resolve/main/${medgemma2_file}"}
medgemma2_path="$work/$medgemma2_file"

sim_medgemma_file=${SIM_MEDGEMMA_GGUF_FILE:-medgemma-1.5-4b-it-UD-IQ2_XXS.gguf}
sim_medgemma_url=${SIM_MEDGEMMA_GGUF_URL:-"https://huggingface.co/unsloth/medgemma-1.5-4b-it-GGUF/resolve/main/${sim_medgemma_file}"}
sim_medgemma_path="$work/$sim_medgemma_file"

pdf_path="/tmp/stethoscore-medgemma-lecture.pdf"
txt_path="$work/stethoscore-medgemma-lecture.txt"
sdk_version=${STUDY_IOS_SDK_VERSION:-27.2}
simulator_sdk="iphonesimulator$sdk_version"
runtime=${STUDY_SIM_RUNTIME:-com.apple.CoreSimulator.SimRuntime.iOS-27-2}
device_type=${STUDY_SIM_DEVICE:-com.apple.CoreSimulator.SimDeviceType.iPhone-17}

for platform in iphoneos iphonesimulator; do
    available=$(xcrun --sdk "$platform" --show-sdk-version)
    if [[ "$available" != "$sdk_version" ]]; then
        printf 'Expected %s SDK %s. Xcode reports %s.\n' "$platform" "$sdk_version" "$available" >&2
        exit 1
    fi
done
xcodebuild -version
sysctl -n machdep.cpu.brand_string hw.memsize hw.ncpu || true

# 1. Generate a real medical lecture PDF to import via PDFKit inside the iOS app.
python3 - "$pdf_path" "$txt_path" <<'PY'
import sys

out_path, txt_path = sys.argv[1], sys.argv[2]
lines = [
    "Stethoscore Cardiology Lecture Notes: Cardiovascular Anatomy and Physiology",
    "1. Coronary Artery Territories: The left anterior descending (LAD) artery supplies",
    "   the anterior wall of the left ventricle and the anterior two-thirds of the",
    "   interventricular septum. The left circumflex (LCx) artery supplies the lateral wall.",
    "   The right coronary artery (RCA) supplies the right ventricle, the inferior wall",
    "   of the left ventricle, and the SA and AV nodes in most right-dominant hearts.",
    "2. Cardiac Valves and Heart Sounds: The mitral (bicuspid) valve separates the left",
    "   atrium from the left ventricle, and the tricuspid valve separates the right atrium",
    "   from the right ventricle. Closure of the mitral and tricuspid valves produces S1",
    "   at the onset of ventricular systole. Closure of the aortic and pulmonary semilunar",
    "   valves produces S2 at the onset of ventricular diastole.",
    "3. Cardiac Conduction System: The sinoatrial (SA) node in the upper right atrium",
    "   is the primary pacemaker. The atrioventricular (AV) node introduces a physiological",
    "   delay allowing atrial contraction to complete ventricular filling before impulses",
    "   conduct rapidly through the bundle of His, bundle branches, and Purkinje fibers.",
    "4. Frank-Starling Mechanism: Increasing ventricular preload (end-diastolic volume)",
    "   stretches cardiac myocytes toward optimal sarcomere overlap, increasing stroke",
    "   volume and cardiac output."
]

with open(txt_path, "w", encoding="utf-8") as tf:
    tf.write("\n".join(lines) + "\n")

def esc(s):
    return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")

ops = ["BT", "/F1 11 Tf", "50 750 Td", "16 TL"]
for i, line in enumerate(lines):
    ops.append(f"({esc(line)}) Tj" if i == 0 else f"T* ({esc(line)}) Tj")
ops.append("ET")
stream = "\n".join(ops).encode("latin-1")

objs = [
    b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
    b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
    b"3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
    b"4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
    f"5 0 obj\n<< /Length {len(stream)} >>\nstream\n".encode("latin-1") + stream + b"\nendstream\nendobj\n",
]
pdf = bytearray(b"%PDF-1.4\n")
offsets = [0]
for obj in objs:
    offsets.append(len(pdf))
    pdf.extend(obj)
xref = len(pdf)
pdf.extend(f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n".encode("latin-1"))
for off in offsets[1:]:
    pdf.extend(f"{off:010d} 00000 n \n".encode("latin-1"))
pdf.extend(f"trailer\n<< /Size {len(objs)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode("latin-1"))
with open(out_path, "wb") as f:
    f.write(pdf)
print(f"Created real PDF at {out_path} ({len(pdf)} bytes)")
PY

llama_pid=''
study_pid=''
device=''
stop_services() {
    if [[ -n "$study_pid" ]]; then
        kill "$study_pid" 2>/dev/null || true
        wait "$study_pid" 2>/dev/null || true
        study_pid=''
    fi
    if [[ -n "$llama_pid" ]]; then
        kill "$llama_pid" 2>/dev/null || true
        wait "$llama_pid" 2>/dev/null || true
        llama_pid=''
    fi
}
cleanup() {
    stop_services
    if [[ -n "$device" ]]; then
        xcrun simctl shutdown "$device" >/dev/null 2>&1 || true
        xcrun simctl delete "$device" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

threads=$(sysctl -n hw.ncpu 2>/dev/null || echo 3)

start_llama() {
    local model_path=$1
    local alias_name=$2
    local log_path=$3
    local ctx_size=${4:-4096}
    local n_threads=${5:-$threads}
    llama-server \
        -m "$model_path" \
        --alias "$alias_name" \
        --host 127.0.0.1 \
        --port 11434 \
        --ctx-size "$ctx_size" \
        --batch-size 256 \
        --ubatch-size 256 \
        --parallel 1 \
        --threads "$n_threads" \
        --gpu-layers 0 \
        --no-repack \
        --no-warmup \
        --flash-attn on \
        --cache-type-k q4_0 \
        --cache-type-v q4_0 \
        --jinja \
        --reasoning off \
        > "$log_path" 2>&1 &
    llama_pid=$!

    if ! curl --silent --show-error --fail --retry 90 --retry-delay 2 --retry-connrefused --retry-all-errors \
        http://127.0.0.1:11434/health; then
        echo "llama-server ($alias_name) failed to become healthy:" >&2
        tail -n 80 "$log_path" >&2 || true
        exit 1
    fi
    printf '\n'
}

start_study_server() {
    local model_name=$1
    local log_path=$2
    PORT=18764 \
    LOCAL_LLM_BASE_URL="http://127.0.0.1:11434/v1" \
    LOCAL_LLM_MODELS="$model_name" \
    LOCAL_LLM_REASONING_EFFORT="none" \
    FREE_INSTANT_MODE="on" \
    FREE_MAX_QUESTIONS="40" \
    FREE_MAX_CARDS="40" \
    FREE_MAX_CASES="10" \
    STUDY_JOB_DIRECTORY="$work/generation-jobs" \
    node Server/server.mjs > "$log_path" 2>&1 &
    study_pid=$!

    local health
    health=$(curl --silent --show-error --fail --retry 12 --retry-delay 1 --retry-connrefused http://127.0.0.1:18764/health)
    printf 'Live Stethoscore /health (%s): %s\n' "$model_name" "$health"
    echo "$health" | node -e '
const h = JSON.parse(require("node:fs").readFileSync(0, "utf8"));
if (!h.freeTier?.configured || !h.freeTier?.instant || !h.freeTier?.providers?.includes("local")) process.exit(1);
if (h.freeTier.limits.questions !== 40 || h.freeTier.limits.cards !== 40 || h.freeTier.limits.cases !== 10) process.exit(1);
'
}

json_warmup() {
    local model_name=$1
    local label=$2
    local reply
    reply=$(curl --silent --show-error --fail http://127.0.0.1:11434/v1/chat/completions \
        -H "Content-Type: application/json" \
        -d "{\"model\":\"$model_name\",\"temperature\":0,\"max_tokens\":24,\"response_format\":{\"type\":\"json_schema\",\"json_schema\":{\"name\":\"ping\",\"strict\":true,\"schema\":{\"type\":\"object\",\"properties\":{\"status\":{\"type\":\"string\"}},\"required\":[\"status\"],\"additionalProperties\":false}}},\"messages\":[{\"role\":\"user\",\"content\":\"Reply with status READY.\"}]}")
    printf 'Warmup (%s / %s): %s\n' "$model_name" "$label" "$reply"
}

# ==============================================================================
# PHASE 1: Live MedGemma 2 E4B (3.76 GB) PDF -> Stethoscore Server verification
# Runs before iPhone 17 Simulator boots while ~5.5 GiB RAM is free on the 7 GiB VM.
# ==============================================================================
echo "=== PHASE 1: Live MedGemma 2 E4B ($medgemma2_file) -> Stethoscore Server ==="
curl -fSL --retry 3 --retry-delay 2 -o "$medgemma2_path" "$medgemma2_url"
ls -lh "$medgemma2_path"

start_llama "$medgemma2_path" "medgemma2" "$diagnostics/llama-medgemma2.log"
json_warmup "medgemma2" "phase1-no-simulator"
start_study_server "medgemma2" "$diagnostics/study-server-phase1.log"

if ! python3 - "$txt_path" "$output/medgemma2-live-output.json" <<'PY'
import json, sys, time, urllib.error, urllib.request

txt_path, out_json = sys.argv[1], sys.argv[2]
with open(txt_path, encoding="utf-8") as f:
    notes = f.read()

body = json.dumps({
    "task": "generate",
    "mode": "mcq",
    "input": notes,
    "instructions": "Write concise cardiovascular anatomy and physiology MCQs (no drugs or clinical treatment plans).",
    "mcq": {"count": 2, "difficulty": "exam"}
}).encode("utf-8")

t0 = time.monotonic()
raw = None
for attempt in (1, 2):
    req = urllib.request.Request(
        "http://127.0.0.1:18764/v1/study",
        data=body,
        headers={"content-type": "application/json", "x-study-tier": "free"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=420) as resp:
            raw = resp.read().decode("utf-8")
        break
    except urllib.error.HTTPError as e:
        err_body = e.read().decode("utf-8", errors="replace")
        if e.code == 502 and attempt < 2:
            print(f"Phase 1 attempt {attempt} returned HTTP 502 ({err_body}); retrying once...", flush=True)
            continue
        raise SystemExit(f"Phase 1 HTTP {e.code}: {err_body}")
elapsed = time.monotonic() - t0
payload = json.loads(raw)
with open(out_json, "w", encoding="utf-8") as f:
    json.dump(payload, f, indent=2)

draft = payload.get("draft") or {}
qs = draft.get("questions") or []
held = payload.get("held") or []
quota = (payload.get("freeQuota") or {}).get("questions") or {}
print(f"Phase 1 MedGemma 2 E4B completed in {elapsed:.1f}s: tier={payload.get('tier')} model={payload.get('model')} title={draft.get('title')!r} kept={len(qs)} held={len(held)} quota={quota}")
for i, q in enumerate(qs, 1):
    print(f"  MedGemma2 Q{i}: {q.get('stem', '')}")
    opts = q.get("options") or []
    idx = q.get("key", 0)
    ans = opts[idx] if isinstance(idx, int) and 0 <= idx < len(opts) else ""
    print(f"    Answer ({idx}): {ans}")

if payload.get("tier") != "free" or payload.get("model") != "medgemma2":
    raise SystemExit(f"Unexpected Phase 1 metadata: {payload}")
if quota.get("limit") != 40:
    raise SystemExit(f"Expected free question quota limit 40, got: {quota}")
if len(qs) + len(held) < 1:
    raise SystemExit(f"Expected >= 1 generated MedGemma 2 question, got kept={len(qs)} held={len(held)}")
PY
then
    echo "=== Phase 1 llama-medgemma2.log (tail) ===" >&2
    tail -n 40 "$diagnostics/llama-medgemma2.log" >&2 || true
    echo "=== Phase 1 study-server-phase1.log ===" >&2
    cat "$diagnostics/study-server-phase1.log" >&2 || true
    exit 1
fi

stop_services
rm -f "$medgemma2_path"
sudo purge 2>/dev/null || purge 2>/dev/null || true

# ==============================================================================
# PHASE 2: Live iOS Simulator App (Stethoscore.app PDFKit -> Server -> MedGemma)
# Booted iOS 27.2 Simulator leaves ~2.1 GiB free RAM on GitHub's free 7 GiB VM,
# so Phase 2 loads MedGemma 1.5 4B UD-IQ2_XXS (1.25 GB) for zero-swap live UI E2E.
# ==============================================================================
echo "=== PHASE 2: Build Stethoscore.app & run live iOS Simulator E2E ==="
device=$(xcrun simctl create "Stethoscore MedGemma E2E" "$device_type" "$runtime")

args=(-project Stethoscore.xcodeproj -scheme Stethoscore -configuration Debug
      -sdk "$simulator_sdk"
      -destination "platform=iOS Simulator,id=$device" -derivedDataPath "$work/DerivedData"
      -parallel-testing-enabled NO ONLY_ACTIVE_ARCH=YES)
xcodebuild "${args[@]}" build-for-testing STUDY_API_BASE_URL="" | tee "$diagnostics/build.log"
app="$work/DerivedData/Build/Products/Debug-iphonesimulator/Stethoscore.app"

rm -rf "$work/DerivedData/Build/Intermediates.noindex" "$work/DerivedData/Index.noindex" "$work/DerivedData/ModuleCache.noindex" || true
sudo purge 2>/dev/null || purge 2>/dev/null || true

curl -fSL --retry 3 --retry-delay 2 -o "$sim_medgemma_path" "$sim_medgemma_url"
ls -lh "$sim_medgemma_path"

xcrun simctl boot "$device"
xcrun simctl bootstatus "$device" -b
xcrun simctl status_bar "$device" override --time '9:41' --batteryState charged --batteryLevel 100 || true
xcrun simctl ui "$device" appearance light || true
xcrun simctl install "$device" "$app"
xcrun simctl launch "$device" app.stethoscore.rebuild >/dev/null 2>&1 || true
sleep 6
xcrun simctl terminate "$device" app.stethoscore.rebuild >/dev/null 2>&1 || true

vm_stat | head -n 12 || true

start_llama "$sim_medgemma_path" "medgemma1.5-4b" "$diagnostics/llama-sim.log" 2048 "$threads"
json_warmup "medgemma1.5-4b" "phase2-with-simulator"
start_study_server "medgemma1.5-4b" "$diagnostics/study-server-phase2.log"

result="$diagnostics/medgemma-e2e.xcresult"
status=0
if ! STUDY_TEST_PDF_PATH="$pdf_path" xcodebuild "${args[@]}" test-without-building \
    -resultBundlePath "$result" \
    -only-testing:StethoscoreUITests/StudyScreenshots/testLiveMedGemmaPDFPipeline | tee "$diagnostics/e2e.log"; then
    status=1
fi

xcrun xcresulttool export attachments --path "$result" --output-path "$work/attachments" || true
mkdir -p "$output/screenshots"
python3 - "$work/attachments" "$output/screenshots" <<'PY'
import os, shutil, sys
src, dst = sys.argv[1], sys.argv[2]
for root, _, files in os.walk(src):
    for f in files:
        if f.lower().endswith(".png"):
            shutil.copy2(os.path.join(root, f), os.path.join(dst, f))
print("Exported screenshots:", sorted(os.listdir(dst)))
PY
cp "$diagnostics/study-server-phase1.log" "$diagnostics/study-server-phase2.log" \
   "$diagnostics/llama-medgemma2.log" "$diagnostics/llama-sim.log" "$output/" 2>/dev/null || true
echo "=== Phase 2 Stethoscore Server Log ==="
cat "$diagnostics/study-server-phase2.log" 2>/dev/null || true
echo "=== Phase 2 llama-server Log (tail) ==="
tail -n 40 "$diagnostics/llama-sim.log" 2>/dev/null || true
echo "=== Generated Job Payloads ==="
python3 - "$work/generation-jobs" <<'PY'
import glob, json, os, sys
root = sys.argv[1]
for path in sorted(glob.glob(os.path.join(root, "**", "*.json"), recursive=True)):
    try:
        with open(path) as f:
            data = json.load(f)
        if isinstance(data, dict) and data.get("status"):
            res = data.get("result") or {}
            draft = res.get("draft") or {}
            qs = draft.get("questions") or res.get("questions") or []
            print(f"Job {os.path.basename(path)}: status={data.get('status')} kept={len(qs)} held={len(res.get('held') or [])} model={res.get('model')}")
            for i, q in enumerate(qs[:5], 1):
                print(f"  Q{i}: {q.get('stem', '')[:160]}")
                opts = q.get("options") or []
                idx = q.get("key", q.get("correctIndex", 0))
                ans = opts[idx] if isinstance(idx, int) and 0 <= idx < len(opts) else ""
                print(f"      Answer: {ans}")
    except Exception as e:
        print(f"Skipping {path}: {e}")
PY
exit "$status"
