#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
work_dir="$(mktemp -d /tmp/kmp-desktop.XXXXXX)"
fixture_pid=''
container_id=''
real_docker=false
cleanup() {
    if [[ -n "$fixture_pid" ]]; then kill "$fixture_pid" 2>/dev/null || true; wait "$fixture_pid" 2>/dev/null || true; fi
    if [[ "$real_docker" == true && "$container_id" =~ ^[a-f0-9]{64}$ ]]; then docker --host "$DOCKER_HOST" rm --force "$container_id"; fi
    # Keep fixture logs in work_dir for inspection.
}
trap cleanup EXIT
if [[ "${1:-}" == '--docker' ]]; then
    real_docker=true
    export DOCKER_HOST="${2:-unix:///var/run/docker.sock}"
    docker --host "$DOCKER_HOST" pull alpine:3.21
    container_id="$(docker --host "$DOCKER_HOST" create --tty --network none --label kmp.desktop-sdk-test=true alpine:3.21 sh -c "printf 'spike-ready\n'; exec sleep 600")"
    docker --host "$DOCKER_HOST" start "$container_id"
else
    export DOCKER_HOST="unix://$work_dir/docker.sock"
    container_id='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'
    python3 -u scripts/desktop-fixture.py "$DOCKER_HOST" "$work_dir/ready" > "$work_dir/fixture.log" 2>&1 &
    fixture_pid=$!
    for _ in {1..100}; do
        [[ -f "$work_dir/ready" ]] && break
        kill -0 "$fixture_pid"
        sleep 0.05
    done
    test -f "$work_dir/ready"
fi
export KMP_DESKTOP_CONTAINER="$container_id"
runtimes=(jvm jsNode)
case "$(uname -s)-$(uname -m)" in
    Darwin-arm64) runtimes+=(macosArm64) ;;
    Darwin-x86_64) ;; # Kotlin 2.5 supports JVM and Node.js on Intel Macs.
    Linux-x86_64) runtimes+=(linuxX64) ;;
    *) echo 'Unsupported test host' >&2; exit 2 ;;
esac
tasks=()
for runtime in "${runtimes[@]}"; do
    tasks+=(":lib:${runtime}Test" --tests '*DesktopTransportTest*')
done
./gradlew -PdesktopTests "${tasks[@]}" --warning-mode=fail --console=plain --max-workers=2
if [[ "$real_docker" == false ]]; then
    # One ping and five rounds of inspect, logs, exec create and exec start.
    expected=$(((1 + 5 * 4) * ${#runtimes[@]}))
    for _ in {1..100}; do
        [[ "$(cat "$work_dir/ready")" == "$expected" ]] && break
        kill -0 "$fixture_pid"
        sleep 0.05
    done
    [[ "$(cat "$work_dir/ready")" == "$expected" ]] || { echo "Expected $expected requests/disconnects across ${runtimes[*]}" >&2; exit 1; }
    echo "Fixture log: $work_dir/fixture.log"
fi
