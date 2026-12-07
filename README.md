# AuditPay AI

[![CI](https://github.com/giselleleaodeoliveiradasilva-lab/auditpay-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/giselleleaodeoliveiradasilva-lab/auditpay-ai/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F)
![Spring AI](https://img.shields.io/badge/Spring%20AI-1.0-6DB33F)

Motor de **análise de risco e antifraude de transações financeiras** (PIX e cartão de crédito).
Combina **regras determinísticas** com **pontuação por IA** (Spring AI) só onde ela agrega valor:
a zona cinzenta, onde as regras sozinhas não decidem bem.

O projeto foi construído para mostrar como colocar um modelo de linguagem num fluxo financeiro **sem abrir mão de
segurança**: a IA nunca aprova nada por falha, não recebe dados pessoais e não consegue ser manipulada pelo conteúdo
que analisa.

---

## Como a decisão é tomada

```mermaid
flowchart TD
    A["POST /api/v1/transactions"] --> B{"Regras duras"}
    B -->|"valor acima do limite por transação<br/>ou acumulado de 24h acima do limite diário"| R["REJECTED"]
    B -->|"valor até o limiar de análise"| OK["APPROVED"]
    B -->|"acima do limiar"| G["UNDER_ANALYSIS<br/>(zona cinzenta)"]
    G --> IA{"IA pontua de 0 a 100"}
    IA -->|"nota abaixo de 30"| OK2["APPROVED"]
    IA -->|"nota 80 ou mais"| R2["REJECTED"]
    IA -->|"nota de 30 a 79"| H["UNDER_ANALYSIS<br/>com a nota registrada"]
    IA -->|"falha, demora ou IA desligada"| H2["UNDER_ANALYSIS<br/>sem nota"]
    H --> M["POST /api/v1/transactions/:id/review<br/>analista decide"]
    H2 --> M
```

O processamento acontece em **três fases**, e a chamada à IA fica **fora de qualquer transação de banco**
(uma IA lenta não segura conexões nem bloqueios):

1. **Registro** (transação curta): regras duras, gravação da transação, da trilha de auditoria e da `Idempotency-Key`.
2. **Pontuação** (sem transação): só para `UNDER_ANALYSIS`, com prazo rígido.
3. **Resolução** (transação curta): aplica a nota e o status final, protegido por `@Version`. Se um analista
   decidiu no meio do caminho, a decisão dele prevalece e a da IA é descartada.

## Decisões de projeto

| Tema | Decisão |
|---|---|
| **Falha fechada** | Se a IA falhar, demorar, recusar ou responder algo inválido, a transação **permanece em análise humana**. Nunca é aprovada por erro. |
| **Privacidade** | A IA recebe só tipo, valor, hora (UTC) e agregados de 24h do pagador. **Nenhum identificador** de pagador ou recebedor sai do sistema. |
| **Prompt injection** | Prompt de sistema fixo; dados enviados como JSON delimitado, com instrução explícita para não obedecer ao conteúdo. A saída é estruturada e validada: nota de 0 a 100 e motivos de uma **lista fechada** de códigos. |
| **Rejeição é resultado, não erro** | Uma transação rejeitada por regra devolve **201 Created** e fica persistida para auditoria. |
| **Autenticação** | OAuth2 Resource Server com tokens JWT e **um escopo por operação**: quem submete não decide, quem decide não precisa submeter. O analista que revisou é o `sub` do token, gravado na trilha de auditoria. 401/403 também em RFC 7807. |
| **Idempotência** | `Idempotency-Key` com a chave como chave primária no banco: requisições simultâneas com a mesma chave geram **uma única** transação. Mesma chave com payload diferente → 422. |
| **Concorrência** | `@Version` (lock otimista) em toda decisão posterior ao registro: regras, IA e analista não se sobrescrevem. |
| **Auditoria** | Trilha append-only de cada decisão (regras, IA, fallback, revisão manual), só com códigos e números. |
| **Logs** | Sem valores nem identificadores das partes em logs ou `toString()`; o texto do modelo nunca é logado. |
| **Erros** | Todos em RFC 7807 (`application/problem+json`), com `type` estável, `instance` e `timestamp`. |
| **Domínio puro** | Regras (`HardRuleEngine`, `AiDecisionPolicy`) sem dependência de Spring; a IA entra por uma porta (`RiskScoringPort`). |

## Stack

Java 21 · Spring Boot 3.5 (Web, Data JPA, Validation, Security, Actuator) · Spring AI 1.0 (`ChatClient`, Anthropic) ·
Flyway · H2 (desenvolvimento) / PostgreSQL 17 (produção) · Micrometer + Prometheus · springdoc-openapi
(Swagger UI) · Docker e Docker Compose · JUnit 5, Mockito, AssertJ, MockMvc, Testcontainers.

## Como rodar

**Pré-requisito:** JDK 21. O Maven vem embutido (`mvnw`).

```bash
./mvnw spring-boot:run          # Linux, macOS, Git Bash
mvnw.cmd spring-boot:run        # Windows (cmd/PowerShell)
```

A aplicação sobe em `http://localhost:8080` com H2 em memória e **IA desligada**: a zona cinzenta fica para análise
humana. Não é preciso nenhuma chave de IA.

### Tokens de acesso

Toda a API exige um token JWT (`Authorization: Bearer <token>`); só o health check e a documentação são abertos.
Localmente, a aplicação aceita tokens HS256 assinados com uma chave de desenvolvimento, e dois scripts os geram:

```bash
TOKEN=$(scripts/dev-token.sh)                                   # Linux, macOS, Git Bash
```

```powershell
$TOKEN = .\scripts\dev-token.ps1                                # Windows (PowerShell)
```

Sem argumentos, o token traz todos os escopos e vale 1 hora. Para simular papéis diferentes, informe o usuário
(`sub`) e os escopos:

```bash
scripts/dev-token.sh analista-maria "transactions:read transactions:review transactions:audit"
```

| Escopo | Permite | Quem usaria |
|---|---|---|
| `transactions:write` | `POST /api/v1/transactions` | Sistema de pagamentos |
| `transactions:read` | Consultar uma transação e listar a fila | Analistas, atendimento |
| `transactions:review` | `POST /{id}/review` | Analistas |
| `transactions:audit` | `GET /{id}/audit` | Auditoria e compliance |
| `metrics:read` | `/actuator/*` (exceto health) | Prometheus |

> A chave de desenvolvimento está no repositório, então é **pública**: só serve para rodar localmente. Em produção,
> a aplicação não tem chave padrão (veja [Produção](#produção-postgresql)).

| Recurso | Endereço |
|---|---|
| Swagger UI (botão **Authorize** para colar o token) | http://localhost:8080/swagger-ui.html |
| Especificação OpenAPI | http://localhost:8080/v3/api-docs |
| Health check | http://localhost:8080/actuator/health |
| Métricas (Prometheus, escopo `metrics:read`) | http://localhost:8080/actuator/prometheus |

### Com Docker Compose (aplicação + PostgreSQL)

Só precisa de Docker; não precisa de JDK.

```bash
docker compose up --build          # http://localhost:8080/swagger-ui.html
docker compose down -v             # derruba e apaga o volume do banco
```

Sobe a aplicação no perfil `prod` contra um PostgreSQL 17, com as migrations aplicadas pelo Flyway na subida.
A imagem é construída em duas etapas (build com o Maven Wrapper; runtime só com JRE), roda com usuário sem
privilégios e usa as camadas do Spring Boot para builds incrementais. As senhas do arquivo são só para uso
local, assim como a chave dos tokens (a mesma de desenvolvimento, então os scripts funcionam sem ajuste). Para
trocá-las ou ligar a IA, crie um `.env` (ignorado pelo git) com `POSTGRES_PASSWORD`, `AUDITPAY_JWT_SECRET`,
`AUDITPAY_AI_PROVIDER=anthropic` e `ANTHROPIC_API_KEY`.

### Coleção do Postman

[`postman/auditpay-ai.postman_collection.json`](postman/auditpay-ai.postman_collection.json): no Postman,
**Import** → selecione o arquivo → **Run collection**. Cobre aprovação, zona cinzenta, rejeição, idempotência,
consulta, 404, validação, fila do analista, revisão manual, trilha de auditoria e segurança (401/403), com testes
automáticos em cada requisição. A coleção gera sozinha os tokens de desenvolvimento; se você trocou
`AUDITPAY_JWT_SECRET`, atualize a variável `jwtSecret`. Pode ser executada várias vezes seguidas: cada execução
usa um pagador e uma `Idempotency-Key` novos.

### Ligando a IA

```bash
export AUDITPAY_AI_PROVIDER=anthropic
export ANTHROPIC_API_KEY=<sua-chave>          # nunca grave a chave em arquivo
export AUDITPAY_AI_MODEL=claude-opus-5-5     # opcional (padrão)
./mvnw spring-boot:run
```

O adaptador usa só a abstração `ChatClient` do Spring AI: trocar de provedor é trocar o starter no `pom.xml` e as
propriedades `spring.ai.<provedor>.*`.

### Produção (PostgreSQL)

```bash
export SPRING_PROFILES_ACTIVE=prod
export DB_URL=jdbc:postgresql://localhost:5432/auditpay DB_USERNAME=... DB_PASSWORD=...
export JWT_ISSUER_URI=https://login.suaempresa.com/realms/auditpay   # provedor OIDC
./mvnw spring-boot:run
```

No perfil `prod`:
- **Tokens:** vêm de um provedor OIDC (Keycloak, Auth0, Entra ID...) em `JWT_ISSUER_URI`. As chaves públicas são
  obtidas do próprio provedor e o `iss` do token é conferido. Os escopos acima precisam estar no claim `scope`.
  Sem `JWT_ISSUER_URI` nem `AUDITPAY_JWT_SECRET`, **a aplicação não sobe**.
- **Swagger:** desligado por padrão (`API_DOCS_ENABLED=true` para ligar).

## API

| Método | Rota | Escopo | Descrição |
|---|---|---|---|
| `POST` | `/api/v1/transactions` | `transactions:write` | Submete uma transação à análise. Aceita o cabeçalho `Idempotency-Key`. |
| `GET` | `/api/v1/transactions/{id}` | `transactions:read` | Consulta o estado atual (inclui `riskScore` quando a IA pontuou). |
| `GET` | `/api/v1/transactions?status=UNDER_ANALYSIS` | `transactions:read` | **Fila do analista**: por status, mais antigas primeiro, paginada (`page`, `size` de 1 a 100). |
| `POST` | `/api/v1/transactions/{id}/review` | `transactions:review` | Revisão manual: o analista (o `sub` do token) decide uma transação `UNDER_ANALYSIS`. |
| `GET` | `/api/v1/transactions/{id}/audit` | `transactions:audit` | **Trilha de auditoria**: cada decisão, em ordem, com fonte, motivos, nota e analista. |

```bash
TOKEN=$(scripts/dev-token.sh)

curl -i -X POST http://localhost:8080/api/v1/transactions \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: pedido-2026-0001" \
  -d '{"payerId":"11111111-1111-1111-1111-111111111111",
       "payeeId":"22222222-2222-2222-2222-222222222222",
       "amount":7500.00,"transactionType":"PIX"}'
```

```http
HTTP/1.1 201
Location: http://localhost:8080/api/v1/transactions/492bc5a8-4991-49a7-8008-7d5090ad1805

{"id":"492bc5a8-4991-49a7-8008-7d5090ad1805","payerId":"11111111-1111-1111-1111-111111111111",
 "payeeId":"22222222-2222-2222-2222-222222222222","amount":7500.00,"transactionType":"PIX",
 "status":"UNDER_ANALYSIS","createdAt":"2026-12-06T19:44:47.854277Z"}
```

```bash
# Fila do analista
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/transactions?status=UNDER_ANALYSIS&size=20"

# Revisão manual
curl -X POST http://localhost:8080/api/v1/transactions/492bc5a8-4991-49a7-8008-7d5090ad1805/review \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"decision":"APPROVED"}'

# Trilha de auditoria
curl -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/api/v1/transactions/492bc5a8-4991-49a7-8008-7d5090ad1805/audit
```

```json
[{"source":"HARD_RULES","resultingStatus":"UNDER_ANALYSIS","reasons":["AMOUNT_ABOVE_ANALYSIS_THRESHOLD"],
  "createdAt":"2026-12-06T19:44:47.854277Z"},
 {"source":"AI_FALLBACK","resultingStatus":"UNDER_ANALYSIS","reasons":["AI_UNAVAILABLE"],
  "createdAt":"2026-12-06T19:44:47.861029Z"},
 {"source":"MANUAL_REVIEW","resultingStatus":"APPROVED","reasons":["ANALYST_DECISION"],
  "decidedBy":"analista-local","createdAt":"2026-12-06T19:52:10.120334Z"}]
```

`decidedBy` só aparece nas revisões manuais. As decisões automáticas e as revisões gravadas antes da migração V4 não
têm analista. A migração **V4** criou a coluna `decided_by` na trilha de auditoria e o índice `(status, created_at)`
que atende à fila do analista.

### Erros (RFC 7807)

| Status | `type` | Quando |
|---|---|---|
| 400 | `urn:auditpay:problem:validation-error` | Campo ou parâmetro inválido (lista em `errors[]`) |
| 400 | `urn:auditpay:problem:malformed-request` | JSON inválido, campo desconhecido, enum inválido, id que não é UUID |
| 400 | `urn:auditpay:problem:invalid-idempotency-key` | `Idempotency-Key` fora do formato |
| 401 | `urn:auditpay:problem:unauthorized` | Sem token, ou token inválido, expirado ou de outro emissor (com `WWW-Authenticate: Bearer`) |
| 403 | `urn:auditpay:problem:forbidden` | Token válido sem o escopo exigido pela operação |
| 404 | `urn:auditpay:problem:transaction-not-found` | Transação inexistente |
| 409 | `urn:auditpay:problem:transaction-already-resolved` | Revisão de uma transação que já foi decidida |
| 409 | `urn:auditpay:problem:concurrent-update` | Decisão gravada ao mesmo tempo por outra parte |
| 422 | `urn:auditpay:problem:idempotency-key-reuse` | Mesma `Idempotency-Key` com payload diferente |
| 500 | `urn:auditpay:problem:internal-error` | Erro inesperado (sem detalhes internos na resposta) |

```json
{"type":"urn:auditpay:problem:validation-error","title":"Dados inválidos","status":400,
 "detail":"Um ou mais campos são inválidos.","instance":"/api/v1/transactions",
 "errors":[{"field":"amount","message":"amount deve ser maior que zero"}],
 "timestamp":"2026-12-06T19:44:59.469734600Z"}
```

## Observabilidade

Métricas de negócio em `/actuator/prometheus` (escopo `metrics:read`), além das padrão do Spring Boot (HTTP, JVM,
pool de conexões).
As etiquetas são de baixa cardinalidade e **nunca** levam valores, ids de transação ou de pagador.

| Métrica | Tipo | Etiquetas | O que responde |
|---|---|---|---|
| `auditpay_decisions_total` | contador | `source`, `status` | Quantas decisões cada fonte toma (regras, IA, fallback, analista) e com qual resultado |
| `auditpay_ai_scoring_seconds` | timer + histograma | `outcome` (`success`, `unavailable`, `error`) | Latência da IA (p95/p99) e taxa de falha |
| `auditpay_ai_discarded_total` | contador | | Decisões da IA descartadas porque um analista decidiu antes |
| `auditpay_idempotency_replays_total` | contador | | Requisições repetidas respondidas pela `Idempotency-Key` |

As decisões são contadas **só depois do commit**: uma gravação desfeita (ex.: a requisição que perde a corrida
da idempotência) não infla os números. Exemplos de consultas:

```promql
# Fração da zona cinzenta que a IA não conseguiu decidir (vai para humanos)
sum(rate(auditpay_decisions_total{source="ai_fallback"}[5m]))
  / sum(rate(auditpay_decisions_total{source="hard_rules",status="under_analysis"}[5m]))

# p95 da latência da IA
histogram_quantile(0.95, sum by (le) (rate(auditpay_ai_scoring_seconds_bucket[5m])))
```

## Configuração

| Propriedade | Padrão | Descrição |
|---|---|---|
| `auditpay.risk.analysis-threshold` | `5000.00` | Acima disto, a transação vai para análise |
| `auditpay.risk.hard-limit` | `50000.00` | Acima disto, `REJECTED` |
| `auditpay.risk.daily-limit` | `100000.00` | Soma de 24h do pagador (não rejeitadas + atual) acima disto, `REJECTED` |
| `auditpay.ai.timeout` | `10s` | Prazo máximo da chamada à IA (`AUDITPAY_AI_TIMEOUT`) |
| `auditpay.ai.approve-below` | `30` | Nota abaixo disto: a IA aprova (`0` = a IA nunca aprova sozinha) |
| `auditpay.ai.reject-at-or-above` | `80` | Nota a partir disto: a IA rejeita |
| `auditpay.security.jwt.issuer-uri` | vazio | Provedor OIDC dos tokens (`JWT_ISSUER_URI`); tem prioridade sobre a chave HS256 |
| `auditpay.security.jwt.hmac-secret` | chave de dev (vazio em `prod`) | Chave dos tokens HS256, mínimo 32 bytes (`AUDITPAY_JWT_SECRET`) |
| `auditpay.security.jwt.issuer` | `auditpay-local` | `iss` exigido nos tokens HS256 (`AUDITPAY_JWT_ISSUER`) |

Valores incoerentes (ex.: limite máximo menor que o limiar, chave de token curta) impedem a aplicação de subir.

## Testes

```bash
./mvnw test
```

Os testes são **determinísticos**: relógio fixo e um fake da porta de pontuação; nenhum teste chama um modelo
real. Cobrem regras de domínio, o adaptador de IA (prazo, recusa, respostas inválidas, blocos de raciocínio,
prompt sem dados pessoais), o orquestrador, as métricas, o contrato HTTP e fluxos de ponta a ponta (incluindo
requisições simultâneas com a mesma `Idempotency-Key`). Os testes de ponta a ponta usam **tokens JWT reais**, que
passam pela mesma validação da aplicação: assinatura, emissor, validade, `sub` e escopo de cada operação.

A suíte de ponta a ponta roda **duas vezes**: em H2 e contra um **PostgreSQL 17 real** via Testcontainers, que
prova migrations, constraints, precisão de datas e concorrência no banco de produção. Sem Docker na máquina, a
parte do PostgreSQL é pulada.

O CI roda a cada push e pull request:
- `./mvnw verify`, exigindo que a suíte do PostgreSQL tenha rodado;
- o `docker compose` completo, com um teste de fumaça usando tokens do `dev-token.sh`: 401/403, criação,
  rejeição, fila, revisão manual, trilha de auditoria e métricas.

## Estrutura

```
src/main/java/br/com/auditpay
├── controller/        API REST
├── service/           Orquestração em três fases e idempotência
├── domain/
│   ├── model/         Transaction, trilha de auditoria, avaliação de risco
│   ├── rules/         HardRuleEngine e AiDecisionPolicy (sem Spring)
│   └── port/          RiskScoringPort: a fronteira com qualquer motor de IA
├── infrastructure/
│   ├── ai/            Adaptador Spring AI e adaptador desligado
│   ├── config/        Propriedades, Clock, OpenAPI
│   ├── metrics/       Métricas de negócio (Micrometer)
│   └── security/      Tokens JWT, escopos e respostas 401/403
├── repository/        Spring Data JPA
├── dto/               Contratos de entrada e saída
└── exception/         Tratamento global RFC 7807
src/main/resources/db/migration   Flyway (V1 a V4)
postman/                          Coleção do Postman
scripts/                          Geração de tokens de desenvolvimento
Dockerfile, docker-compose.yml    Imagem e ambiente local com PostgreSQL
```

## Limitações conhecidas e próximos passos

- **Autorização por escopo, não por dado**: qualquer analista com `transactions:review` decide qualquer
  transação, inclusive uma que ele mesmo submeteu. Segregação de funções (quem submete não revisa) e regras de
  alçada por valor ficariam no serviço.
- **Revogação de tokens**: um token vale até expirar. Em produção, isso depende de tokens curtos emitidos pelo
  provedor OIDC.
- **Actuator na mesma porta**: as métricas exigem o escopo `metrics:read`, mas ficam na porta pública. Em produção,
  o ideal é uma porta de gerenciamento interna (`management.server.port`).
- **Tracing**: não há rastreamento distribuído (OpenTelemetry); as métricas e os logs são a observabilidade atual.
