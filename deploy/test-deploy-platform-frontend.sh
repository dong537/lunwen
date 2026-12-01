#!/usr/bin/env bash
set -Eeuo pipefail

# Isolated behavior tests: no Docker, registry, production host, or network.
SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TEST_ROOT="$(mktemp -d)"
trap 'rm -rf "$TEST_ROOT"' EXIT
OLD_TAG="sha-1111111111111111111111111111111111111111"
OTHER_OLD_TAG="sha-3333333333333333333333333333333333333333"
TARGET_TAG="sha-2222222222222222222222222222222222222222"
export OLD_TAG OTHER_OLD_TAG TARGET_TAG

if [[ ! -f "$SOURCE_DIR/deploy-platform-frontend.sh" ]]; then
  echo 'RED: deploy/deploy-platform-frontend.sh is missing' >&2
  exit 1
fi
mkdir -p "$TEST_ROOT/bin"

cat > "$TEST_ROOT/bin/flock" <<'MOCK'
#!/usr/bin/env bash
[[ "${SCENARIO:-}" != locked ]]
MOCK

cat > "$TEST_ROOT/bin/curl" <<'MOCK'
#!/usr/bin/env bash
set -Eeuo pipefail
printf 'curl %s\n' "$*" >> "$CASE_ROOT/calls"
[[ "${SCENARIO:-}" != public-unreachable ]] || exit 7
if [[ "$*" == *'/api/health'* ]]; then
  if [[ "${SCENARIO:-}" == public-health-fails ]]; then
    printf '{"status":"DOWN"}\n'
  else
    printf '{"status":"UP"}\n'
  fi
fi
MOCK

cat > "$TEST_ROOT/bin/sudo" <<'MOCK'
#!/usr/bin/env bash
set -Eeuo pipefail
[[ "${1:-}" == -n ]] && shift
if [[ "${1:-}" == true ]]; then
  [[ "${SCENARIO:-}" != sudo-fails ]]
  exit
fi
if [[ "${1:-}" == env ]]; then
  shift
  while [[ "${1:-}" == *=* ]]; do
    export "${1%%=*}=${1#*=}"
    shift
  done
fi
[[ "${1:-}" == docker ]] || exit 99
shift
printf '%s | %s\n' "${IMAGE_TAG:-}" "$*" >> "$CASE_ROOT/calls"

service_from_id() {
  case "$1" in
    backend-*|platform-*|frontend-*|postgres-*) printf '%s\n' "${1%%-*}" ;;
    *) return 1 ;;
  esac
}
service_tag() { cat "$CASE_ROOT/$1-running-tag"; }
image_id_for_ref() {
  local ref="${1#docker.io/}" repo tag
  repo="${ref%%:*}"
  tag="${ref##*:}"
  printf 'sha256:%s-%s\n' "${repo##*/}" "$tag"
}
target_failed() {
  case "${SCENARIO:-}" in
    old-image-missing|restore-pull-fails|restore-image-moved|restore-up-fails|restore-unhealthy|different-old-tags)
      return 0 ;;
    *) return 1 ;;
  esac
}

if [[ "${1:-}" == inspect ]]; then
  format="${3:-}"
  id="${4:-}"
  service="$(service_from_id "$id")"
  tag="$(service_tag "$service")"
  case "$format" in
    '{{.Config.Image}}')
      if [[ "${SCENARIO:-}" == invalid-current-ref && "$service" == platform && ! -f "$CASE_ROOT/started" ]]; then
        printf 'untrusted/other:latest\n'
      elif [[ "$service" == postgres ]]; then
        printf 'postgres:16-alpine\n'
      else
        printf '15688463267/thesis-%s:%s\n' "$service" "$tag"
      fi
      ;;
    '{{.Image}}')
      if [[ -f "$CASE_ROOT/started" && "${SCENARIO:-}" == "$service-image-changed" ]]; then
        printf 'sha256:unexpected-%s\n' "$service"
      elif [[ "$tag" == "$TARGET_TAG" && "${SCENARIO:-}" == "$service-wrong-image" ]]; then
        printf 'sha256:wrong-target-%s\n' "$service"
      else
        image_id_for_ref "15688463267/thesis-$service:$tag"
      fi
      ;;
    '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}')
      if [[ "$tag" == "$TARGET_TAG" && ( "${SCENARIO:-}" == "$service-unhealthy" || "${SCENARIO:-}" == target-unhealthy || ( "${SCENARIO:-}" == stale-upstream && "$service" == platform ) ) ]]; then
        printf 'unhealthy\n'
      elif [[ "$tag" == "$TARGET_TAG" && "$service" == frontend ]] && target_failed; then
        printf 'unhealthy\n'
      elif [[ "$tag" != "$TARGET_TAG" && -f "$CASE_ROOT/started" && "${SCENARIO:-}" == restore-unhealthy ]]; then
        printf 'unhealthy\n'
      else
        printf 'healthy\n'
      fi
      ;;
    *) exit 1 ;;
  esac
  exit 0
fi

if [[ "${1:-}" == image && "${2:-}" == inspect ]]; then
  if [[ "${3:-}" == -f ]]; then ref="${5:-}"; else ref="${3:-}"; fi
  if [[ "$ref" == sha256:* ]]; then
    case "${SCENARIO:-}" in
      old-image-missing|restore-pull-fails|restore-image-moved) exit 1 ;;
    esac
    printf '%s\n' "$ref"
  else
    [[ "$ref" != *"$TARGET_TAG"* || "${SCENARIO:-}" != target-image-missing ]] || exit 1
    if [[ "$ref" != *"$TARGET_TAG"* && "${SCENARIO:-}" == restore-image-moved ]]; then
      printf 'sha256:moved-tag\n'
    else
      image_id_for_ref "$ref"
    fi
  fi
  exit 0
fi

if [[ "${1:-}" == tag ]]; then
  [[ "${2:-}" == sha256:* && "${3:-}" == 15688463267/thesis-*:* ]]
  exit
fi

if [[ "${1:-}" == exec ]]; then
  service="$(service_from_id "${2:-}")"
  tag="$(service_tag "$service")"
  if [[ "$service" == platform ]]; then
    [[ "$*" == *'curl -fsS --max-time 15 http://backend:18098/api/inspections/health'* ]] || exit 1
    count=0
    [[ ! -f "$CASE_ROOT/platform-engine-checks" ]] || count="$(cat "$CASE_ROOT/platform-engine-checks")"
    count=$((count + 1))
    printf '%s\n' "$count" > "$CASE_ROOT/platform-engine-checks"
    case "${SCENARIO:-}" in
      engine-always-fails|noop-engine-fails) exit 1 ;;
      engine-target-fails) [[ "$tag" != "$TARGET_TAG" ]] || exit 1 ;;
      engine-final-fails) [[ "$tag" != "$TARGET_TAG" || "$count" -lt 2 ]] || exit 1 ;;
    esac
  elif [[ "$service" == frontend ]]; then
    [[ "$*" == *'wget -q -T 15 -O - http://127.0.0.1:8080/api/health'* ]] || exit 1
    [[ "${SCENARIO:-}" != local-health-fails || "$tag" != "$TARGET_TAG" ]] || exit 1
    [[ "${SCENARIO:-}" != local-health-always-fails ]] || exit 1
    if [[ "${SCENARIO:-}" == stale-upstream ]]; then
      [[ "$(cat "$CASE_ROOT/platform-epoch")" == "$(cat "$CASE_ROOT/frontend-upstream-epoch")" ]] || exit 1
    fi
  else
    exit 1
  fi
  printf '{"status":"UP"}\n'
  exit 0
fi

[[ "${1:-}" == compose ]] || exit 98
shift
while [[ "${1:-}" == -* ]]; do
  case "$1" in
    -p|--env-file|-f) shift 2 ;;
    *) exit 97 ;;
  esac
done
command="${1:-}"
shift || true
case "$command" in
  config) [[ "${SCENARIO:-}" != config-fails ]] ;;
  ps)
    [[ "${1:-}" == -q ]] || exit 1
    service="${2:-}"
    [[ "$service" != backend || "${SCENARIO:-}" != missing-service ]] || exit 0
    if [[ -f "$CASE_ROOT/started" && "${SCENARIO:-}" == "$service-changed" ]]; then
      printf '%s-changed\n' "$service"
    elif [[ -f "$CASE_ROOT/$service-generation" ]]; then
      printf '%s-%s\n' "$service" "$(cat "$CASE_ROOT/$service-generation")"
    else
      printf '%s-original\n' "$service"
    fi
    ;;
  pull)
    service="${1:-}"
    [[ "$service" == platform || "$service" == frontend ]] || exit 1
    [[ "${SCENARIO:-}" != "$service-pull-fails" ]] || exit 1
    [[ "$IMAGE_TAG" == "$TARGET_TAG" || "${SCENARIO:-}" != restore-pull-fails ]] || exit 1
    ;;
  up)
    [[ "${1:-}" == -d && "${2:-}" == --no-deps && "${3:-}" == --force-recreate && "${4:-}" == --pull && "${5:-}" == never ]] || exit 1
    service="${6:-}"
    [[ "$service" == platform || "$service" == frontend ]] || exit 1
    [[ $# == 6 ]] || exit 1
    : > "$CASE_ROOT/started"
    if [[ "$service" == platform ]]; then
      epoch="$(cat "$CASE_ROOT/platform-epoch")"
      printf '%s\n' "$((epoch + 1))" > "$CASE_ROOT/platform-epoch"
    else
      cp "$CASE_ROOT/platform-epoch" "$CASE_ROOT/frontend-upstream-epoch"
    fi
    printf '%s\n' "$IMAGE_TAG" > "$CASE_ROOT/$service-running-tag"
    printf '%s\n' "$IMAGE_TAG" > "$CASE_ROOT/$service-generation"
    [[ "$IMAGE_TAG" != "$TARGET_TAG" || "${SCENARIO:-}" != "$service-up-fails" ]] || exit 1
    [[ "$IMAGE_TAG" == "$TARGET_TAG" || "${SCENARIO:-}" != restore-up-fails ]] || exit 1
    ;;
  *) exit 1 ;;
esac
MOCK
chmod +x "$TEST_ROOT/bin"/*
export PATH="$TEST_ROOT/bin:$PATH"

setup_case() {
  local name="$1"
  export CASE_ROOT="$TEST_ROOT/$name" SCENARIO="$name"
  mkdir -p "$CASE_ROOT"
  cp "$SOURCE_DIR/deploy-platform-frontend.sh" "$CASE_ROOT/deploy-platform-frontend.sh"
  printf 'IMAGE_TAG=%s\n' "$OLD_TAG" > "$CASE_ROOT/release.env"
  printf 'EXAMPLE=value\n' > "$CASE_ROOT/.env"
  printf 'services: {}\n' > "$CASE_ROOT/compose.prod.yaml"
  for marker in current-tag backend-current-tag platform-current-tag frontend-current-tag; do
    printf 'preserve-%s\n' "$marker" > "$CASE_ROOT/$marker"
  done
  for service in backend postgres platform frontend; do
    printf '%s\n' "$OLD_TAG" > "$CASE_ROOT/$service-running-tag"
  done
  : > "$CASE_ROOT/calls"
  printf '0\n' > "$CASE_ROOT/platform-epoch"
  printf '0\n' > "$CASE_ROOT/frontend-upstream-epoch"
  (cd "$CASE_ROOT" && sha256sum .env release.env compose.prod.yaml *current-tag) > "$CASE_ROOT/config-before"
}

run_prepared() {
  local name="$1" expected="$2" tag="${3:-$TARGET_TAG}" status=0
  bash "$CASE_ROOT/deploy-platform-frontend.sh" "$tag" > "$CASE_ROOT/output" 2>&1 || status=$?
  if [[ "$status" != "$expected" ]]; then
    cat "$CASE_ROOT/output" >&2
    echo "$name: expected exit $expected, got $status" >&2
    exit 1
  fi
  (cd "$CASE_ROOT" && sha256sum --check config-before) > /dev/null
  ! grep -Eq 'compose .* up .* (backend|postgres)( |$)' "$CASE_ROOT/calls"
  printf 'PASS %s\n' "$name"
}

run_case() { setup_case "$1"; run_prepared "$1" "$2" "${3:-$TARGET_TAG}"; }
assert_no_updates() { ! grep -Eq 'compose .* (pull|up) ' "$CASE_ROOT/calls"; }
assert_restored() {
  [[ "$(cat "$CASE_ROOT/platform-running-tag")" == "$OLD_TAG" ]]
  [[ "$(cat "$CASE_ROOT/frontend-running-tag")" == "${1:-$OLD_TAG}" ]]
}

run_case success 0
grep -q 'Platform/frontend deployment succeeded' "$CASE_ROOT/output"
[[ "$(cat "$CASE_ROOT/platform-running-tag")" == "$TARGET_TAG" ]]
[[ "$(cat "$CASE_ROOT/frontend-running-tag")" == "$TARGET_TAG" ]]
grep -q 'backend before: container=backend-original image=sha256:' "$CASE_ROOT/output"
grep -q 'backend after: container=backend-original image=sha256:' "$CASE_ROOT/output"
grep -q 'postgres before: container=postgres-original image=sha256:' "$CASE_ROOT/output"
grep -q 'postgres after: container=postgres-original image=sha256:' "$CASE_ROOT/output"
grep -q "platform deployed: .*image=15688463267/thesis-platform:$TARGET_TAG image_id=sha256:" "$CASE_ROOT/output"
grep -q "frontend deployed: .*image=15688463267/thesis-frontend:$TARGET_TAG image_id=sha256:" "$CASE_ROOT/output"
platform_pull="$(grep -n 'compose .* pull platform$' "$CASE_ROOT/calls" | cut -d: -f1)"
frontend_pull="$(grep -n 'compose .* pull frontend$' "$CASE_ROOT/calls" | cut -d: -f1)"
platform_up="$(grep -n 'compose .* up .* platform$' "$CASE_ROOT/calls" | cut -d: -f1)"
frontend_up="$(grep -n 'compose .* up .* frontend$' "$CASE_ROOT/calls" | cut -d: -f1)"
[[ "$platform_pull" -lt "$platform_up" && "$frontend_pull" -lt "$platform_up" && "$platform_up" -lt "$frontend_up" ]]
engine_check="$(grep -n 'exec platform-.* curl -fsS --max-time 15 http://backend:18098/api/inspections/health$' "$CASE_ROOT/calls" | head -n 1 | cut -d: -f1)"
[[ "$platform_up" -lt "$engine_check" && "$engine_check" -lt "$frontend_up" ]]
[[ "$(cat "$CASE_ROOT/platform-engine-checks")" == 2 ]]

run_case invalid 2 sha-invalid
assert_no_updates
run_case locked 3
assert_no_updates
run_case sudo-fails 4
assert_no_updates
setup_case missing-config
rm "$CASE_ROOT/.env"
# The missing file is intentional for this preflight failure.
sed -i '/[ *]\.env$/d' "$CASE_ROOT/config-before"
run_prepared missing-config 4
assert_no_updates
run_case missing-service 4
assert_no_updates
run_case config-fails 4
assert_no_updates
run_case invalid-current-ref 4
assert_no_updates

setup_case noop
printf '%s\n' "$TARGET_TAG" > "$CASE_ROOT/platform-running-tag"
printf '%s\n' "$TARGET_TAG" > "$CASE_ROOT/frontend-running-tag"
run_prepared noop 0
assert_no_updates
grep -q 'image inspect -f {{.Id}}' "$CASE_ROOT/calls"
setup_case platform-wrong-image
printf '%s\n' "$TARGET_TAG" > "$CASE_ROOT/platform-running-tag"
printf '%s\n' "$TARGET_TAG" > "$CASE_ROOT/frontend-running-tag"
run_prepared noop-wrong-image 1
assert_no_updates
setup_case noop-engine-fails
printf '%s\n' "$TARGET_TAG" > "$CASE_ROOT/platform-running-tag"
printf '%s\n' "$TARGET_TAG" > "$CASE_ROOT/frontend-running-tag"
run_prepared noop-engine-fails 1
assert_no_updates

for scenario in target-image-missing platform-pull-fails frontend-pull-fails; do
  run_case "$scenario" 5
  ! grep -q 'compose .* up ' "$CASE_ROOT/calls"
  assert_restored
done

for scenario in platform-up-fails frontend-up-fails platform-unhealthy frontend-unhealthy target-unhealthy platform-wrong-image frontend-wrong-image local-health-fails public-unreachable public-health-fails; do
  run_case "$scenario" 1
  assert_restored
  grep -q 'Rollback succeeded' "$CASE_ROOT/output"
done

for scenario in engine-target-fails engine-final-fails stale-upstream; do
  run_case "$scenario" 1
  assert_restored
  grep -q 'Rollback succeeded' "$CASE_ROOT/output"
  grep -q "$OLD_TAG | compose .* up .* frontend$" "$CASE_ROOT/calls"
  if [[ "$scenario" != engine-final-fails ]]; then
    ! grep -q "$TARGET_TAG | compose .* up .* frontend$" "$CASE_ROOT/calls"
  fi
done
for scenario in engine-always-fails local-health-always-fails; do
  run_case "$scenario" 1
  assert_restored
  grep -q 'Manual recovery required' "$CASE_ROOT/output"
done

# These faults begin only after target platform creation, after baseline capture.
for scenario in backend-changed postgres-changed backend-image-changed postgres-image-changed; do
  run_case "$scenario" 1
  grep -q 'Immutable service changed' "$CASE_ROOT/output"
  grep -q 'Manual recovery required' "$CASE_ROOT/output"
done

run_case old-image-missing 1
assert_restored
grep -q "$OLD_TAG | compose .* pull platform$" "$CASE_ROOT/calls"
grep -q "$OLD_TAG | compose .* pull frontend$" "$CASE_ROOT/calls"
for scenario in restore-pull-fails restore-image-moved restore-up-fails restore-unhealthy; do
  run_case "$scenario" 1
  grep -q 'Manual recovery required' "$CASE_ROOT/output"
done
! grep -q "$OLD_TAG | compose .* up " "$TEST_ROOT/restore-image-moved/calls"

setup_case different-old-tags
printf '%s\n' "$OTHER_OLD_TAG" > "$CASE_ROOT/frontend-running-tag"
run_prepared different-old-tags 1
assert_restored "$OTHER_OLD_TAG"
grep -q "$OLD_TAG | compose .* up .* platform$" "$CASE_ROOT/calls"
grep -q "$OTHER_OLD_TAG | compose .* up .* frontend$" "$CASE_ROOT/calls"

setup_case markers-absent
rm "$CASE_ROOT"/*current-tag
sed -i '/current-tag$/d' "$CASE_ROOT/config-before"
run_prepared markers-absent 0
[[ ! -e "$CASE_ROOT/current-tag" && ! -e "$CASE_ROOT/backend-current-tag" && ! -e "$CASE_ROOT/platform-current-tag" && ! -e "$CASE_ROOT/frontend-current-tag" ]]
echo 'All platform/frontend deployment behavior checks passed.'
