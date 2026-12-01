#!/usr/bin/env bash
set -Eeuo pipefail

TARGET_TAG="${1:-}"
if [[ $# != 1 ]] || ! [[ "$TARGET_TAG" =~ ^sha-[0-9a-f]{40}$ ]]; then
  echo "Usage: $0 sha-<40 lowercase hex characters>" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="$ROOT/.env"
RELEASE_FILE="$ROOT/release.env"
COMPOSE_FILE="$ROOT/compose.prod.yaml"
PUBLIC_URL="https://docx-check.test.chatgqt.top"

# Share the lock with full, frontend-only, and engine-only deployment paths.
exec 9>"$ROOT/deploy.lock"
if ! flock -n 9; then
  echo 'Another deployment is running; no services changed.' >&2
  exit 3
fi
sudo -n true || { echo 'Passwordless sudo is required.' >&2; exit 4; }
for required in "$ENV_FILE" "$RELEASE_FILE" "$COMPOSE_FILE"; do
  [[ -f "$required" ]] || { echo "Missing $required; no services changed." >&2; exit 4; }
done

# IMAGE_TAG is overridden only for each process. Production configuration and
# all version-marker files remain read-only, even on success or rollback.
compose_for() {
  local tag="$1"
  shift
  sudo -n env IMAGE_TAG="$tag" docker compose -p docx-check \
    --env-file "$ENV_FILE" --env-file "$RELEASE_FILE" \
    -f "$COMPOSE_FILE" "$@"
}

container_id() { compose_for "$TARGET_TAG" ps -q "$1"; }
image_ref() { printf '15688463267/thesis-%s:%s\n' "$1" "$2"; }
single_value() { [[ -n "$1" && "$1" != *$'\n'* ]]; }

declare -A INITIAL_CONTAINER INITIAL_IMAGE PREVIOUS_REF PREVIOUS_TAG TARGET_IMAGE
declare -A ATTEMPTED=([platform]=0 [frontend]=0)

if ! compose_for "$TARGET_TAG" config -q; then
  echo 'Compose configuration is invalid; no services changed.' >&2
  exit 4
fi
for service in backend postgres platform frontend; do
  if ! id="$(container_id "$service")" || ! single_value "$id" ||
     ! image="$(sudo -n docker inspect -f '{{.Image}}' "$id")" || ! single_value "$image"; then
    echo "Cannot capture the running $service container and image; no services changed." >&2
    exit 4
  fi
  INITIAL_CONTAINER[$service]="$id"
  INITIAL_IMAGE[$service]="$image"
done
for service in platform frontend; do
  if ! ref="$(sudo -n docker inspect -f '{{.Config.Image}}' "${INITIAL_CONTAINER[$service]}")"; then
    echo "Cannot inspect the current $service image; no services changed." >&2
    exit 4
  fi
  case "$ref" in
    "15688463267/thesis-$service:sha-"*|"docker.io/15688463267/thesis-$service:sha-"*) ;;
    *) echo "Unexpected current $service image reference: $ref; no services changed." >&2; exit 4 ;;
  esac
  tag="${ref##*:}"
  if ! [[ "$tag" =~ ^sha-[0-9a-f]{40}$ ]]; then
    echo "Invalid current $service image tag; no services changed." >&2
    exit 4
  fi
  PREVIOUS_REF[$service]="$ref"
  PREVIOUS_TAG[$service]="$tag"
done

wait_healthy() {
  local service="$1" timeout="$2" id state=unknown elapsed
  if ! id="$(container_id "$service")" || ! single_value "$id"; then
    echo "$service has no unique running container." >&2
    return 1
  fi
  for ((elapsed = 0; elapsed < timeout; elapsed += 2)); do
    state="$(sudo -n docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null || printf unknown)"
    case "$state" in
      healthy) return 0 ;;
      unhealthy|exited|dead)
        echo "$service health is $state." >&2
        return 1 ;;
    esac
    sleep 2
  done
  echo "$service health timed out (state=$state)." >&2
  return 1
}

immutable_services_unchanged() {
  local service id image result=0
  for service in backend postgres; do
    if ! id="$(container_id "$service")" || ! single_value "$id" ||
       ! image="$(sudo -n docker inspect -f '{{.Image}}' "$id")" ||
       [[ "$id" != "${INITIAL_CONTAINER[$service]}" || "$image" != "${INITIAL_IMAGE[$service]}" ]]; then
      echo "Immutable service changed: $service; its container ID and image ID must remain unchanged." >&2
      result=1
    fi
  done
  return "$result"
}

service_matches() {
  local service="$1" tag="$2" expected_image="$3" id ref image
  if ! id="$(container_id "$service")" || ! single_value "$id" ||
     ! ref="$(sudo -n docker inspect -f '{{.Config.Image}}' "$id")" ||
     ! image="$(sudo -n docker inspect -f '{{.Image}}' "$id")"; then
    echo "Cannot verify the running $service image." >&2
    return 1
  fi
  case "$ref" in
    "15688463267/thesis-$service:$tag"|"docker.io/15688463267/thesis-$service:$tag") ;;
    *) echo "$service is running an unexpected image reference: $ref." >&2; return 1 ;;
  esac
  if [[ "$image" != "$expected_image" ]]; then
    echo "$service is running a different image ID than expected." >&2
    return 1
  fi
}

frontend_reaches_platform() {
  local id
  id="$(container_id frontend)" || return 1
  sudo -n docker exec "$id" wget -q -T 15 -O - http://127.0.0.1:8080/api/health |
    grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'
}

platform_reaches_backend() {
  local id
  id="$(container_id platform)" || return 1
  if ! sudo -n docker exec "$id" curl -fsS --max-time 15 http://backend:18098/api/inspections/health |
    grep -q 'UP'; then
    echo 'Platform cannot reach the preserved backend inspection service.' >&2
    return 1
  fi
}

public_smoke() {
  curl --fail --silent --show-error --connect-timeout 10 --max-time 20 \
    --output /dev/null "$PUBLIC_URL/" || return 1
  curl --fail --silent --show-error --connect-timeout 10 --max-time 20 \
    "$PUBLIC_URL/api/health" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'
}

check_services() {
  wait_healthy platform 240 && wait_healthy frontend 120 &&
    wait_healthy backend 120 && wait_healthy postgres 90 &&
    immutable_services_unchanged && platform_reaches_backend && frontend_reaches_platform
}

print_immutable_evidence() {
  local phase="$1" service id image
  for service in backend postgres; do
    if [[ "$phase" == before ]]; then
      id="${INITIAL_CONTAINER[$service]}"
      image="${INITIAL_IMAGE[$service]}"
    else
      id="$(container_id "$service")" || return 1
      image="$(sudo -n docker inspect -f '{{.Image}}' "$id")" || return 1
    fi
    printf '%s %s: container=%s image=%s\n' "$service" "$phase" "$id" "$image"
  done
}

print_deployed_evidence() {
  local service id ref image
  for service in platform frontend; do
    id="$(container_id "$service")" || return 1
    ref="$(sudo -n docker inspect -f '{{.Config.Image}}' "$id")" || return 1
    image="$(sudo -n docker inspect -f '{{.Image}}' "$id")" || return 1
    printf '%s deployed: container=%s image=%s image_id=%s\n' "$service" "$id" "$ref" "$image"
  done
}

restore_service() {
  local service="$1" ref="${PREVIOUS_REF[$1]}" tag="${PREVIOUS_TAG[$1]}" image="${INITIAL_IMAGE[$1]}" restored_image
  # Restore the exact image actually used before this attempt, not a shared
  # release tag. Platform/frontend may intentionally run different releases.
  if sudo -n docker image inspect "$image" >/dev/null 2>&1; then
    if ! sudo -n docker tag "$image" "$ref"; then
      echo "Cannot retag the original local $service image." >&2
      return 1
    fi
  elif ! compose_for "$tag" pull "$service"; then
    echo "The original $service image is unavailable locally and cannot be pulled." >&2
    return 1
  fi
  if ! restored_image="$(sudo -n docker image inspect -f '{{.Id}}' "$ref")" || [[ "$restored_image" != "$image" ]]; then
    echo "The old $service tag no longer resolves to its original image ID; refusing an unsafe rollback." >&2
    return 1
  fi
  compose_for "$tag" up -d --no-deps --force-recreate --pull never "$service" &&
    wait_healthy "$service" 240 && service_matches "$service" "$tag" "$image"
}

restore_previous() {
  local service result=0
  echo 'Deployment failed; restoring application services to their original images.' >&2
  # Recreating platform changes its IP. Recreate the original frontend as well
  # so Nginx cannot retain the removed platform address. Attempt both recoveries
  # even if one fails; never recreate dependencies.
  for service in platform frontend; do
    if [[ "${ATTEMPTED[$service]}" == 1 || ( "$service" == frontend && "${ATTEMPTED[platform]}" == 1 ) ]]; then
      if ! restore_service "$service"; then result=1; fi
    elif ! service_matches "$service" "${PREVIOUS_TAG[$service]}" "${INITIAL_IMAGE[$service]}"; then
      result=1
    fi
  done
  if ! immutable_services_unchanged; then result=1; fi
  if ! check_services; then result=1; fi
  if [[ "$result" == 0 ]]; then
    echo 'Rollback succeeded; production configuration and version markers were not modified.' >&2
  else
    echo 'Manual recovery required: automatic rollback did not pass verification.' >&2
  fi
  return "$result"
}

on_signal() {
  trap - INT TERM
  echo 'Deployment interrupted.' >&2
  if [[ "${ATTEMPTED[platform]}" == 1 || "${ATTEMPTED[frontend]}" == 1 ]]; then
    restore_previous || true
  fi
  exit 1
}

print_immutable_evidence before

if [[ "${PREVIOUS_TAG[platform]}" == "$TARGET_TAG" && "${PREVIOUS_TAG[frontend]}" == "$TARGET_TAG" ]]; then
  # Same tags are not proof of a healthy release. This path is read-only.
  for service in platform frontend; do
    if ! image="$(sudo -n docker image inspect -f '{{.Id}}' "$(image_ref "$service" "$TARGET_TAG")")" ||
       ! single_value "$image" || ! service_matches "$service" "$TARGET_TAG" "$image"; then
      echo 'Existing target release failed image verification; no services changed.' >&2
      exit 1
    fi
  done
  if ! check_services || ! public_smoke; then
    echo 'Existing target release failed health checks; no services changed.' >&2
    exit 1
  fi
  print_immutable_evidence after
  print_deployed_evidence
  echo "Platform/frontend deployment succeeded: $TARGET_TAG (already running; no recreation)."
  exit 0
fi

# Complete both pulls and capture both immutable target image IDs before the
# first service is recreated. Pull failures leave every container untouched.
for service in platform frontend; do
  if ! compose_for "$TARGET_TAG" pull "$service"; then
    echo "Cannot pull the target $service image; no services changed." >&2
    exit 5
  fi
done
for service in platform frontend; do
  if ! image="$(sudo -n docker image inspect -f '{{.Id}}' "$(image_ref "$service" "$TARGET_TAG")")" || ! single_value "$image"; then
    echo "Cannot verify the target $service image ID; no services changed." >&2
    exit 5
  fi
  TARGET_IMAGE[$service]="$image"
done
if ! immutable_services_unchanged; then
  echo 'The protected services changed before deployment; no target services were recreated.' >&2
  exit 1
fi

deploy_targets() {
  local service
  for service in platform frontend; do
    ATTEMPTED[$service]=1
    compose_for "$TARGET_TAG" up -d --no-deps --force-recreate --pull never "$service" || return 1
    wait_healthy "$service" 240 || return 1
    service_matches "$service" "$TARGET_TAG" "${TARGET_IMAGE[$service]}" || return 1
    immutable_services_unchanged || return 1
    if [[ "$service" == platform ]]; then
      platform_reaches_backend || return 1
    fi
  done
  check_services && public_smoke
}

trap on_signal INT TERM
if ! deploy_targets; then
  restore_previous || true
  exit 1
fi
trap - INT TERM
print_immutable_evidence after
print_deployed_evidence
echo "Platform/frontend deployment succeeded: $TARGET_TAG"
echo 'backend/postgres container IDs and image IDs are unchanged; all configuration and tag files are unchanged.'
