#!/usr/bin/env bash
set -euo pipefail
umask 077

base=${CHAT_BOOK_DEPLOY_DIR:-"$HOME/.local/share/chat-book"}
repo="$base/repository.git"
state="$base/state"
project=chat-book-app
backends=(gateway agent user article interaction chat)
frontends=(frontend admin-frontend)
declare -A service_dir=(
  [gateway]=chat-book-cloud-gateway
  [agent]=chat-book-cloud-agent
  [user]=chat-book-cloud-user
  [article]=chat-book-cloud-article
  [interaction]=chat-book-cloud-interaction
  [chat]=chat-book-cloud-chat
  [frontend]=chat-book-ui-blog
  [admin-frontend]=chat-book-ui-admin
)
declare -A backend_port=(
  [gateway]=8080 [agent]=8087 [user]=8083
  [article]=8082 [interaction]=8084 [chat]=8085
)
declare -a selected=()

select_services() {
  local before=$1 after=$2 path service
  local -A changed=()
  while IFS= read -r -d '' path; do
    case "$path" in
      docker-compose.dev.yml)
        for service in "${backends[@]}" "${frontends[@]}"; do changed[$service]=1; done
        ;;
      pom.xml|.mvn/*|chat-book-cloud-api/*|chat-book-cloud-dependencies/*|chat-book-cloud-framework/*)
        for service in "${backends[@]}"; do changed[$service]=1; done
        ;;
      *)
        for service in "${backends[@]}" "${frontends[@]}"; do
          if [[ "$path" == "${service_dir[$service]}/"* ]]; then changed[$service]=1; fi
        done
        ;;
    esac
  done < <(git --git-dir="$repo" diff --no-renames --name-only -z "$before" "$after")
  for service in "${backends[@]}" "${frontends[@]}"; do
    if [[ -n ${changed[$service]:-} ]]; then selected+=("$service"); fi
  done
}

compose_at() {
  local release="$base/releases/$1"
  shift
  docker compose --project-directory "$release" --project-name "$project" \
    --env-file "$base/config/infrastructure.env" --env-file "$base/config/lan.env" \
    -f "$release/docker-compose.dev.yml" -f "$base/config/compose.lan.yaml" "$@" </dev/null
}

build_sources() {
  local release=$1 service node_bin
  local -a modules=() npm_projects=() settings=()
  for service in "${selected[@]}"; do
    if [[ -n ${backend_port[$service]:-} ]]; then
      modules+=("${service_dir[$service]}")
    else
      npm_projects+=("${service_dir[$service]}")
    fi
  done
  if (( ${#modules[@]} )); then
    install -d -m 700 "$base/cache/maven"
    if [[ -f "$base/cache/maven/lan-settings.xml" ]]; then settings=(-s /maven/lan-settings.xml); fi
    local module_list
    module_list=$(IFS=,; printf '%s' "${modules[*]}")
    docker run --rm --pull never --user "$(id -u):$(id -g)" -e HOME=/maven -e MAVEN_CONFIG=/maven \
      -v "$base/cache/maven:/maven" -v "$release:/src" -w /src maven:3.9-eclipse-temurin-17 \
      mvn -B -ntp "${settings[@]}" -T 1 -Dmaven.repo.local=/maven/repository \
      -DskipTests -pl "$module_list" -am clean package </dev/null
  fi
  if (( ${#npm_projects[@]} )); then
    install -d -m 700 "$base/cache/npm"
    node_bin=$(find "$HOME/.nvm/versions/node" -maxdepth 1 -type d -name 'v24.*' -print | sort -V | tail -n 1)
    test -x "$node_bin/bin/npm"
    export PATH="$node_bin/bin:$PATH"
    for service in "${npm_projects[@]}"; do
      (
        umask 022
        cd "$release/$service"
        npm ci --cache "$base/cache/npm" --prefer-offline --no-audit --fund=false </dev/null
        npm run build </dev/null
        chmod -R a+rX dist
      )
    done
  fi
}

wait_for_services() {
  local revision=$1 service address
  local -a targets=()
  for service in "${selected[@]}"; do
    if [[ -n ${backend_port[$service]:-} ]]; then
      targets+=("$service:${backend_port[$service]}")
    fi
  done
  if (( ${#targets[@]} )); then
    docker run --rm -i --pull never --network "${project}_chat-book-net" \
      node:24-alpine node - "${targets[@]}" <<'JS' || return 1
const net = require('node:net');
const { setTimeout: sleep } = require('node:timers/promises');
const check = async (target) => {
  const [host, port] = target.split(':');
  for (let attempt = 0; attempt < 30; attempt++) {
    const ok = await new Promise((resolve) => {
      const socket = net.createConnection({ host, port: Number(port) });
      const finish = (result) => { socket.destroy(); resolve(result); };
      socket.setTimeout(1500, () => finish(false));
      socket.once('error', () => finish(false));
      socket.once('connect', () => finish(true));
    });
    if (ok) return console.log(target + ' ready');
    await sleep(2000);
  }
  throw Error(target + ' did not start listening');
};
Promise.all(process.argv.slice(2).map(check)).catch((error) => {
  console.error(error.message);
  process.exit(1);
});
JS
  fi
  for service in frontend admin-frontend; do
    address=$(compose_at "$revision" port "$service" 80) || return 1
    curl -fsS --retry 6 --retry-all-errors --retry-delay 2 --max-time 5 \
      "http://$address/" -o /dev/null || return 1
    printf '%s HTTP ready\n' "$service"
  done
}

write_revision() {
  local file=$1 revision=$2
  printf '%s\n' "$revision" >"$file.tmp"
  mv -f -- "$file.tmp" "$file"
}

if [[ ${1:-} == --plan && $# == 3 ]]; then
  before=$(git --git-dir="$repo" rev-parse --verify "$2^{commit}")
  after=$(git --git-dir="$repo" rev-parse --verify "$3^{commit}")
  select_services "$before" "$after"
  if (( ${#selected[@]} )); then printf '%s\n' "${selected[@]}"; fi
  exit 0
fi
if [[ $# != 0 && ( $# != 1 || $1 != --retry ) ]]; then
  echo 'Usage: lan-release.sh [--retry | --plan BEFORE AFTER]' >&2
  exit 2
fi

install -d -m 700 "$base/logs" "$state"
exec 9>"$base/deploy.lock"
flock -n 9 || exit 0
commit=$(git --git-dir="$repo" rev-parse --verify 'refs/heads/master^{commit}')
read -r previous <"$state/deployed"
git --git-dir="$repo" cat-file -e "$previous^{commit}"
if [[ "$commit" == "$previous" ]]; then exit 0; fi
if [[ ${1:-} != --retry && -f "$state/attempted" && "$(<"$state/attempted")" == "$commit" ]]; then exit 0; fi

exec >>"$base/logs/$commit.log" 2>&1
printf '\n[%s] %s -> %s\n' "$(date -Is)" "$previous" "$commit"
write_revision "$state/attempted" "$commit"
trap 'printf "[%s] Release failed at line %s\n" "$(date -Is)" "$LINENO"' ERR
select_services "$previous" "$commit"
if (( ! ${#selected[@]} )); then
  write_revision "$state/deployed" "$commit"
  echo 'No running application services changed.'
  exit 0
fi
printf 'Services: %s\n' "${selected[*]}"

release="$base/releases/$commit"
rollback_release="$base/releases/$previous"
for worktree in "$release" "$rollback_release"; do
  if [[ ! -e "$worktree" ]]; then
    git --git-dir="$repo" worktree add --detach "$worktree" "${worktree##*/}"
  fi
  test "$(git -C "$worktree" rev-parse HEAD)" = "${worktree##*/}"
done

for service in "${selected[@]}"; do
  rollback_image="chat-book-rollback/$service:$previous"
  if docker image inspect "$rollback_image" >/dev/null 2>&1; then
    continue
  fi
  current_release=$(docker inspect "$service" --format '{{index .Config.Labels "com.docker.compose.project.working_dir"}}')
  if [[ "$current_release" == "$release" ]]; then
    printf 'Cannot back up %s: candidate %s is already running.\n' "$service" "$commit" >&2
    exit 1
  fi
  current_image=$(docker inspect "$service" --format '{{.Image}}')
  docker image tag "$current_image" "$rollback_image"
done
build_sources "$release"
compose_at "$commit" build "${selected[@]}"

if compose_at "$commit" up -d --no-deps --no-build --pull never "${selected[@]}" && wait_for_services "$commit"; then
  write_revision "$state/deployed" "$commit"
  printf '[%s] Released %s\n' "$(date -Is)" "$commit"
else
  printf 'Verification failed. Restoring %s\n' "$previous"
  for service in "${selected[@]}"; do
    previous_tag=$(compose_at "$previous" config --format json "$service" |
      python3 -c 'import json, sys; print(json.load(sys.stdin)["services"][sys.argv[1]]["image"])' "$service")
    docker image tag "chat-book-rollback/$service:$previous" "$previous_tag"
  done
  compose_at "$previous" up -d --no-deps --no-build --pull never "${selected[@]}"
  wait_for_services "$previous"
  exit 1
fi
