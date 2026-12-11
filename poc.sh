#!/usr/bin/env bash
# POC AWS Emulator — sobe o emulador, cria a infra e testa o serviço de pedidos.
#
#   ./poc.sh all      sobe tudo e roda os testes de ponta a ponta (padrão)
#   ./poc.sh up       constrói a imagem, sobe o emulador e cria fila/tabela/bucket
#   ./poc.sh test     roda os testes de integração contra o emulador
#   ./poc.sh run      sobe a aplicação (porta 8080) apontando para o emulador
#   ./poc.sh status   mostra o estado do emulador e dos recursos
#   ./poc.sh down     derruba o emulador (o estado é descartado)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

EMU_VERSION="${EMU_VERSION:-1.0.322}"
IMAGE="${IMAGE:-aws-emulator-poc:${EMU_VERSION}}"
CONTAINER="${CONTAINER:-aws-emulator-poc}"
PORT="${EMU_PORT:-9297}"

EMU_HOME="${HOME}/.aws/emulator"
EMU_DIR="${EMU_HOME}/${PORT}"
ENDPOINT="https://127.0.0.1:${PORT}"
ENV_FILE="${ROOT}/.env.emulator"

QUEUE="orders-queue"
TABLE="orders"
BUCKET="poc-orders-receipts"

# ---------------------------------------------------------------- helpers
info() { printf '\033[1;34m▶\033[0m %s\n' "$*"; }
ok()   { printf '\033[1;32m✔\033[0m %s\n' "$*"; }
die()  { printf '\033[1;31m✖\033[0m %s\n' "$*" >&2; exit 1; }

require() {
  for bin in "$@"; do
    command -v "$bin" >/dev/null 2>&1 || die "'$bin' não encontrado no PATH."
  done
}

load_env() {
  [[ -f "$ENV_FILE" ]] || die "Emulador não está de pé. Rode: ./poc.sh up"
  # shellcheck disable=SC1090
  source "$ENV_FILE"
}

# Trava de segurança: nunca executar contra uma conta AWS real.
assert_local() {
  [[ "${AWS_ENDPOINT_URL:-}" == https://127.0.0.1:* ]] \
    || die "AWS_ENDPOINT_URL não aponta para o emulador local. Abortando."
  local account
  account="$(awsl sts get-caller-identity --query Account --output text)"
  [[ "$account" == "000000000000" ]] \
    || die "Conta '$account' não é a do emulador (000000000000). Abortando."
}

# AWS CLI: usa a do host se existir; senão, roda a CLI oficial em container
# compartilhando a rede do emulador (funciona em Linux, macOS e Windows/WSL).
awsl() {
  if command -v aws >/dev/null 2>&1; then
    aws --no-cli-pager "$@"
  else
    docker run --rm \
      --network "container:${CONTAINER}" \
      -v "${EMU_DIR}:${EMU_DIR}:ro" \
      -e AWS_ENDPOINT_URL="$ENDPOINT" \
      -e AWS_SHARED_CREDENTIALS_FILE="${EMU_DIR}/emulator_credentials" \
      -e AWS_CONFIG_FILE="${EMU_DIR}/config" \
      -e AWS_CA_BUNDLE="${EMU_DIR}/ca.pem" \
      -e AWS_EC2_METADATA_DISABLED=true \
      -e AWS_DISABLE_HOST_PREFIX_INJECTION=true \
      -e AWS_REGION=us-east-1 -e AWS_DEFAULT_REGION=us-east-1 \
      public.ecr.aws/aws-cli/aws-cli:latest --no-cli-pager "$@"
  fi
}

write_env() {
  cat > "$ENV_FILE" <<EOF
# Gerado por poc.sh — use: source .env.emulator
export AWS_ENDPOINT_URL=${ENDPOINT}
export AWS_SHARED_CREDENTIALS_FILE=${EMU_DIR}/emulator_credentials
export AWS_CONFIG_FILE=${EMU_DIR}/config
export AWS_CA_BUNDLE=${EMU_DIR}/ca.pem
export AWS_EC2_METADATA_DISABLED=true
export AWS_DISABLE_HOST_PREFIX_INJECTION=true
export AWS_REGION=us-east-1
export AWS_DEFAULT_REGION=us-east-1
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
EOF
}

wait_ready() {
  info "Aguardando o emulador ficar saudável..."
  for _ in $(seq 1 60); do
    if [[ -f "${EMU_DIR}/ca.pem" && -f "${EMU_DIR}/emulator_credentials" ]] \
       && curl -fsS --cacert "${EMU_DIR}/ca.pem" "${ENDPOINT}/__admin/health" >/dev/null 2>&1; then
      ok "Emulador pronto em ${ENDPOINT}"
      return 0
    fi
    sleep 1
  done
  docker logs --tail 50 "$CONTAINER" >&2 || true
  die "Emulador não respondeu em 60s."
}

# ---------------------------------------------------------------- comandos
cmd_up() {
  require docker curl

  if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
    info "Construindo imagem ${IMAGE} (só na primeira vez, ~1 min)..."
    docker build --build-arg "EMULATOR_VERSION=${EMU_VERSION}" -t "$IMAGE" "${ROOT}/emulator"
  fi

  if [[ "$(docker inspect -f '{{.State.Running}}' "$CONTAINER" 2>/dev/null || true)" == "true" ]]; then
    info "Container ${CONTAINER} já está rodando; reaproveitando."
  else
    docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
    # Chaves e certificado mudam a cada start: remove os antigos para não ler arquivo velho.
    mkdir -p "$EMU_HOME"
    rm -f "${EMU_DIR}/ca.pem" "${EMU_DIR}/emulator_credentials" "${EMU_DIR}/config"

    info "Subindo o emulador (porta ${PORT}, só em 127.0.0.1)..."
    docker run -d --name "$CONTAINER" \
      --user "$(id -u):$(id -g)" \
      --memory=2g --memory-swap=2g \
      -p "127.0.0.1:${PORT}:${PORT}" \
      -e HOME="$HOME" -v "${EMU_HOME}:${EMU_HOME}" \
      "$IMAGE" -b 0.0.0.0 -p "$PORT" --telemetry off >/dev/null
  fi

  wait_ready
  write_env
  cmd_seed
  ok "Ambiente pronto. Para usar no seu terminal: source .env.emulator"
}

cmd_seed() {
  load_env
  assert_local
  info "Criando recursos (idempotente)..."

  awsl sqs create-queue --queue-name "$QUEUE" >/dev/null
  ok "SQS: ${QUEUE}"

  if ! awsl dynamodb describe-table --table-name "$TABLE" >/dev/null 2>&1; then
    awsl dynamodb create-table \
      --table-name "$TABLE" \
      --attribute-definitions AttributeName=orderId,AttributeType=S \
      --key-schema AttributeName=orderId,KeyType=HASH \
      --billing-mode PAY_PER_REQUEST >/dev/null
  fi
  # A tabela fica alguns segundos em CREATING: espera antes de liberar os testes.
  awsl dynamodb wait table-exists --table-name "$TABLE"
  ok "DynamoDB: ${TABLE}"

  if ! awsl s3api head-bucket --bucket "$BUCKET" >/dev/null 2>&1; then
    awsl s3api create-bucket --bucket "$BUCKET" >/dev/null
  fi
  ok "S3: ${BUCKET}"
}

mvn_cmd() {
  if [[ -x "${ROOT}/app/mvnw" ]]; then echo "./mvnw"; else require mvn; echo "mvn"; fi
}

cmd_test() {
  load_env
  assert_local
  require java
  info "Rodando testes de integração contra o emulador..."
  (cd "${ROOT}/app" && $(mvn_cmd) -B -ntp verify)
  ok "Testes passaram."
}

cmd_run() {
  load_env
  assert_local
  require java
  info "Subindo a aplicação em http://localhost:8080 ..."
  (cd "${ROOT}/app" && $(mvn_cmd) -B -ntp spring-boot:run)
}

cmd_status() {
  docker ps --filter "name=^${CONTAINER}$" --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
  load_env
  curl -fsS --cacert "$AWS_CA_BUNDLE" "${AWS_ENDPOINT_URL}/__admin/health" && echo
  awsl sqs get-queue-attributes --queue-url "$(awsl sqs get-queue-url --queue-name "$QUEUE" --query QueueUrl --output text)" \
    --attribute-names ApproximateNumberOfMessages --output table
  awsl dynamodb scan --table-name "$TABLE" --select COUNT --output table
  awsl s3 ls "s3://${BUCKET}/receipts/" || true
}

cmd_down() {
  docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
  rm -f "$ENV_FILE"
  ok "Emulador removido (estado descartado)."
}

case "${1:-all}" in
  up)     cmd_up ;;
  seed)   cmd_seed ;;
  test)   cmd_test ;;
  run)    cmd_run ;;
  status) cmd_status ;;
  down)   cmd_down ;;
  all)    cmd_up && cmd_test ;;
  *)      sed -n '2,10p' "$0"; exit 1 ;;
esac
