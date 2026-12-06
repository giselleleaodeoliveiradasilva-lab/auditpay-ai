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
| **Idempotência** | `Idempotency-Key` com a chave como chave primária no banco: requisições simultâneas com a mesma chave geram **uma única** transação. Mesma chave com payload diferente → 422. |
| **Concorrência** | `@Version` (lock otimista) em toda decisão posterior ao registro: regras, IA e analista não se sobrescrevem. |
| **Auditoria** | Trilha append-only de cada decisão (regras, IA, fallback, revisão manual), só com códigos e números. |
| **Logs** | Sem valores nem identificadores das partes em logs ou `toString()`; o texto do modelo nunca é logado. |
| **Erros** | Todos em RFC 7807 (`application/problem+json`), com `type` estável, `instance` e `timestamp`. |
| **Domínio puro** | Regras (`HardRuleEngine`, `AiDecisionPolicy`) sem dependência de Spring; a IA entra por uma porta (`RiskScoringPort`). |

## Stack

Java 21 · Spring Boot 3.5 (Web, Data JPA, Validation, Actuator) · Spring AI 1.0 (`ChatClient`, Anthropic) ·
Flyway · H2 (desenvolvimento) / PostgreSQL 17 (produção) · Micrometer + Prometheus · springdoc-openapi
(Swagger UI) · Docker e Docker Compose · JUnit 5, Mockito, AssertJ, MockMvc, Testcontainers.

## Como rodar

**Pré-requisito:** JDK 21. O Maven vem embutido (`mvnw`).

```bash
./mvnw spring-boot:run          # Linux, macOS, Git Bash
mvnw.cmd spring-boot:run        # Windows (cmd/PowerShell)
```

A aplicação sobe em `http://localhost:8080` com H2 em memória e **IA desligada**: a zona cinzenta fica para análise
humana. Não é preciso nenhuma chave.

| Recurso | Endereço |
|---|---|
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Especificação OpenAPI | http://localhost:8080/v3/api-docs |
| Health check | http://localhost:8080/actuator/health |
| Métricas (Prometheus) | http://localhost:8080/actuator/prometheus |

### Com Docker Compose (aplicação + PostgreSQL)

Só precisa de Docker; não precisa de JDK.

```bash
docker compose up --build          # http://localhost:8080/swagger-ui.html
docker compose down -v             # derruba e apaga o volume do banco
```

Sobe a aplicação no perfil `prod` contra um PostgreSQL 17, com as migrations aplicadas pelo Flyway na subida.
A imagem é construída em duas etapas (build com o Maven Wrapper; runtime só com JRE), roda com usuário sem
privilégios e usa as camadas do Spring Boot para builds incrementais. As senhas do arquivo são só para uso
local; para trocá-las ou ligar a IA, crie um `.env` (ignorado pelo git) com `POSTGRES_PASSWORD`,
`AUDITPAY_AI_PROVIDER=anthropic` e `ANTHROPIC_API_KEY`.

### Coleção do Postman

[`postman/auditpay-ai.postman_collection.json`](postman/auditpay-ai.postman_collection.json): no Postman,
**Import** → selecione o arquivo → **Run collection**. Cobre aprovação, zona cinzenta, rejeição, idempotência,
consulta, 404, validação e revisão manual, com testes automáticos em cada requisição. Pode ser executada várias
vezes seguidas: cada execução usa um pagador e uma `Idempotency-Key` novos.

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
./mvnw spring-boot:run
```

No perfil `prod`, o Swagger fica desligado por padrão (`API_DOCS_ENABLED=true` para ligar).

## API

| Método | Rota | Descrição |
|---|---|---|
| `POST` | `/api/v1/transactions` | Submete uma transação à análise. Aceita o cabeçalho `Idempotency-Key`. |
| `GET` | `/api/v1/transactions/{id}` | Consulta o estado atual (inclui `riskScore` quando a IA pontuou). |
| `POST` | `/api/v1/transactions/{id}/review` | Revisão manual: um analista decide uma transação `UNDER_ANALYSIS`. |

```bash
curl -i -X POST http://localhost:8080/api/v1/transactions \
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
curl -X POST http://localhost:8080/api/v1/transactions/492bc5a8-4991-49a7-8008-7d5090ad1805/review \
  -H "Content-Type: application/json" -d '{"decision":"APPROVED"}'
```

### Erros (RFC 7807)

| Status | `type` | Quando |
|---|---|---|
| 400 | `urn:auditpay:problem:validation-error` | Campo inválido (lista em `errors[]`) |
| 400 | `urn:auditpay:problem:malformed-request` | JSON inválido, campo desconhecido, enum inválido, id que não é UUID |
| 400 | `urn:auditpay:problem:invalid-idempotency-key` | `Idempotency-Key` fora do formato |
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

Métricas de negócio em `/actuator/prometheus`, além das padrão do Spring Boot (HTTP, JVM, pool de conexões).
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

Valores incoerentes (ex.: limite máximo menor que o limiar) impedem a aplicação de subir.

## Testes

```bash
./mvnw test
```

Os testes são **determinísticos**: relógio fixo e um fake da porta de pontuação; nenhum teste chama um modelo
real. Cobrem regras de domínio, o adaptador de IA (prazo, recusa, respostas inválidas, blocos de raciocínio,
prompt sem dados pessoais), o orquestrador, as métricas, o contrato HTTP e fluxos de ponta a ponta (incluindo
requisições simultâneas com a mesma `Idempotency-Key`).

A suíte de ponta a ponta roda **duas vezes**: em H2 e contra um **PostgreSQL 17 real** via Testcontainers, que
prova migrations, constraints, precisão de datas e concorrência no banco de produção. Sem Docker na máquina, a
parte do PostgreSQL é pulada.

O CI roda a cada push e pull request:
- `./mvnw verify`, exigindo que a suíte do PostgreSQL tenha rodado;
- o `docker compose` completo, com um teste de fumaça (criação, rejeição, revisão manual e métricas).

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
│   └── metrics/       Métricas de negócio (Micrometer)
├── repository/        Spring Data JPA
├── dto/               Contratos de entrada e saída
└── exception/         Tratamento global RFC 7807
src/main/resources/db/migration   Flyway (V1 a V3)
postman/                          Coleção do Postman
Dockerfile, docker-compose.yml    Imagem e ambiente local com PostgreSQL
```

## Limitações conhecidas e próximos passos

- **Sem autenticação**: a API é aberta, inclusive a revisão manual, que não registra quem decidiu. Em produção,
  exigiria autenticação e o analista na trilha de auditoria.
- **Actuator na mesma porta**: `/actuator/prometheus` e `/actuator/metrics` ficam abertos junto com a API. Em
  produção, deveriam ir para uma porta de gerenciamento interna (`management.server.port`) ou exigir
  autenticação.
- **Tracing**: não há rastreamento distribuído (OpenTelemetry); as métricas e os logs são a observabilidade atual.
