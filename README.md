# POC: ambiente AWS local com AWS Emulator

Um microsserviço Spring Boot recebe pedidos pelo **SQS**, grava no **DynamoDB** e salva um comprovante no **S3**.
Este repositório sobe todo esse ambiente na sua máquina com um único comando. Não é preciso conta AWS, chamado nem custo.

```
POST /orders ──► SQS (orders-queue) ──► OrderQueueListener ──► DynamoDB (orders)
                                                         └──► S3 (poc-orders-receipts/receipts/<id>.json)
```

## Pré-requisitos

- Docker
- Java 21 e Maven 3.9+
- curl
- AWS CLI v2 é **opcional**: se não estiver instalada, o script usa a CLI oficial em container.

## Uso

```bash
chmod +x poc.sh
./poc.sh            # sobe o emulador, cria fila/tabela/bucket e roda os testes E2E
```

| Comando | O que faz |
|---|---|
| `./poc.sh up` | Constrói a imagem (só na 1ª vez), sobe o emulador em `127.0.0.1:9297` e cria os recursos |
| `./poc.sh test` | Roda `mvn verify` com os testes de integração contra o emulador |
| `./poc.sh run` | Sobe a aplicação em `localhost:8080` apontando para o emulador |
| `./poc.sh status` | Mostra saúde do emulador, mensagens na fila, itens na tabela e objetos no bucket |
| `./poc.sh down` | Derruba o emulador. O estado é descartado |

### Demo manual

```bash
./poc.sh up
./poc.sh run            # em outro terminal:

curl -s -X POST localhost:8080/orders \
  -H 'Content-Type: application/json' \
  -d '{"customer":"Maria","amount":199.90}'
# {"orderId":"<id>","status":"QUEUED"}

curl -s localhost:8080/orders/<id>
# {"orderId":"<id>","customer":"Maria","amount":199.9,"processedAt":"...","receipt":"receipts/<id>.json"}

source .env.emulator && aws s3 ls s3://poc-orders-receipts/receipts/
```

## Como funciona

1. **Emulador em container.** A AWS não publica uma imagem pronta, então `emulator/Dockerfile` instala o RPM oficial em uma imagem baseada no Amazon Linux 2023. A versão fica fixada em `EMU_VERSION` (padrão `1.0.322`).
2. **Credenciais e TLS.** A cada start, o emulador gera chaves, um `config` e um CA próprio em `~/.aws/emulator/9297/`. O script grava `.env.emulator` com as variáveis que apontam para esses arquivos.
3. **Recursos.** `poc.sh seed` cria a fila, a tabela e o bucket de forma idempotente. Antes de liberar os testes, ele espera a tabela sair de `CREATING`.
4. **App.** `AwsClientsConfig` configura os clientes do SDK v2 assim:
   - `endpointOverride` apontando para o emulador;
   - `forcePathStyle` no S3;
   - confiança no `ca.pem` do emulador **somente nos clientes AWS**, carregando o certificado num truststore em memória sem alterar o truststore global da JVM.
5. **Testes.** `OrderFlowIntegrationTest` publica uma mensagem e espera, com Awaitility, o item no DynamoDB e o comprovante no S3. Ele também valida a idempotência: uma mensagem reentregue não duplica nem sobrescreve nada.

## Travas de segurança

- O emulador escuta só em `127.0.0.1`.
- O script aborta se `sts get-caller-identity` não retornar a conta do emulador (`000000000000`).
- A aplicação recusa subir se o endpoint não for `https://127.0.0.1:<porta>`.
- O teste de integração só roda quando `AWS_ENDPOINT_URL` aponta para `127.0.0.1`.

## Usando no CI (GitHub Actions)

```yaml
- uses: actions/setup-java@v4
  with: { distribution: temurin, java-version: '21', cache: maven }
- run: ./poc.sh all
- if: always()
  run: ./poc.sh down
```

Cada job recebe um ambiente isolado e descartável.

## Limitações (importante)

- O emulador **não simula** throttling, falhas, snapshot/restore nem diferenças entre regiões. Testes de resiliência e a validação final devem rodar na AWS real.
- A fidelidade varia por serviço e por operação. Consulte os testes de fidelidade publicados pela AWS para os serviços que você usa.
- O estado vive só enquanto o container existe. Por isso, `up` sempre recria os recursos.
- Chaves e certificado mudam a cada restart. Depois de um `down`/`up`, rode `source .env.emulator` de novo.

## Próximos passos sugeridos

- DLQ com `RedrivePolicy` e teste de mensagem inválida.
- Trocar o polling manual por `@SqsListener` (Spring Cloud AWS).
- Criar os recursos via Terraform ou CDK apontando para o emulador, no lugar dos comandos da CLI.
