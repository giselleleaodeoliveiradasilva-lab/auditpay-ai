package br.com.auditpay.controller;

import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.dto.AuditEntryDTO;
import br.com.auditpay.dto.PageResponseDTO;
import br.com.auditpay.dto.ReviewRequestDTO;
import br.com.auditpay.dto.TransactionRequestDTO;
import br.com.auditpay.dto.TransactionResponseDTO;
import br.com.auditpay.service.ProcessingResult;
import br.com.auditpay.service.TransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.UUID;

/**
 * Camada HTTP: valida, delega ao serviço e monta a resposta. Sem regra de negócio;
 * erros sobem para o {@code GlobalExceptionHandler}.
 */
@RestController
@RequestMapping("/api/v1/transactions")
@Tag(name = "Transações", description = "Submissão à análise de risco, consulta, fila de revisão e auditoria")
public class TransactionController {

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";
    private static final String PROBLEM_JSON = "application/problem+json";
    static final int MAX_PAGE_SIZE = 100;

    private final TransactionService service;

    public TransactionController(TransactionService service) {
        this.service = service;
    }

    /**
     * Submete uma transação à análise de risco.
     * <ul>
     *   <li>{@code 201 Created} com {@code Location}: o campo {@code status} traz o resultado
     *       (APPROVED, UNDER_ANALYSIS ou REJECTED); rejeição por regra é resultado de negócio, não erro.</li>
     *   <li>Com o cabeçalho {@code Idempotency-Key}, repetir a requisição devolve o mesmo resultado, com o
     *       cabeçalho {@code Idempotent-Replayed: true}, sem processar de novo.</li>
     *   <li>{@code 400}: payload ou chave de idempotência inválidos. {@code 422}: chave reutilizada com
     *       payload diferente.</li>
     * </ul>
     */
    @Operation(
            summary = "Submete uma transação à análise de risco",
            description = """
                    Avalia a transação pelas regras duras e, na zona cinzenta, pela IA. O resultado vem no campo \
                    `status`: `APPROVED`, `UNDER_ANALYSIS` ou `REJECTED`. **Rejeição por regra também é 201**: \
                    é um resultado de negócio, persistido para auditoria.

                    Envie `Idempotency-Key` para tornar a chamada segura contra repetição: a mesma chave com o \
                    mesmo payload devolve a transação original (com `Idempotent-Replayed: true`); com payload \
                    diferente, devolve 422.

                    Escopo exigido: `transactions:write`.""")
    @ApiResponse(responseCode = "201", description = "Transação processada (veja o campo status)",
            headers = {
                    @Header(name = "Location", description = "URL de consulta da transação"),
                    @Header(name = IDEMPOTENT_REPLAYED_HEADER,
                            description = "`true` quando a resposta é a repetição de uma Idempotency-Key já usada")
            },
            content = @Content(schema = @Schema(implementation = TransactionResponseDTO.class)))
    @ApiResponse(responseCode = "400", description = "Payload inválido ou Idempotency-Key fora do formato",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "validation-error", value = """
                            {"type":"urn:auditpay:problem:validation-error","title":"Dados inválidos","status":400,
                             "detail":"Um ou mais campos são inválidos.","instance":"/api/v1/transactions",
                             "errors":[{"field":"amount","message":"amount deve ser maior que zero"}],
                             "timestamp":"2026-12-06T19:44:59.469Z"}""")))
    @ApiResponse(responseCode = "409", description = "Conflito de concorrência ou de integridade",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "Idempotency-Key reutilizada com payload diferente",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping
    public ResponseEntity<TransactionResponseDTO> create(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(examples = {
                    @ExampleObject(name = "Aprovada (R$ 200,00)", value = """
                            {"payerId":"11111111-1111-1111-1111-111111111111",
                             "payeeId":"22222222-2222-2222-2222-222222222222",
                             "amount":200.00,"transactionType":"PIX"}"""),
                    @ExampleObject(name = "Zona cinzenta (R$ 7.500,00)", value = """
                            {"payerId":"11111111-1111-1111-1111-111111111111",
                             "payeeId":"22222222-2222-2222-2222-222222222222",
                             "amount":7500.00,"transactionType":"PIX"}"""),
                    @ExampleObject(name = "Rejeitada por limite (R$ 60.000,00)", value = """
                            {"payerId":"11111111-1111-1111-1111-111111111111",
                             "payeeId":"22222222-2222-2222-2222-222222222222",
                             "amount":60000.00,"transactionType":"CREDIT_CARD"}""")
            }))
            @Valid @RequestBody TransactionRequestDTO request,
            @Parameter(in = ParameterIn.HEADER, name = IDEMPOTENCY_KEY_HEADER, required = false,
                    description = "Chave de idempotência: 1 a 100 caracteres entre letras, números, '.', '_', '-' e ':'",
                    example = "pedido-2026-0001")
            @RequestHeader(name = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey) {
        ProcessingResult result = service.processTransaction(request, idempotencyKey);
        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(result.transaction().id())
                .toUri();

        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED).location(location);
        if (result.replayed()) {
            response.header(IDEMPOTENT_REPLAYED_HEADER, "true");
        }
        return response.body(result.transaction());
    }

    /**
     * Revisão manual: um analista aprova ou rejeita uma transação em análise.
     * {@code 409} se ela já foi decidida ou se outra decisão foi gravada ao mesmo tempo.
     */
    @Operation(summary = "Revisão manual de uma transação em análise",
            description = """
                    Um analista decide uma transação em `UNDER_ANALYSIS`: `APPROVED` ou `REJECTED`. A decisão entra \
                    na trilha de auditoria como `MANUAL_REVIEW`; a nota da IA, se houver, é preservada.

                    Transação já decidida (pelas regras, pela IA ou por outro analista) → **409** \
                    `transaction-already-resolved`. Decisão gravada ao mesmo tempo por outra parte → **409** \
                    `concurrent-update`.

                    O analista é identificado pelo token (`sub`) e gravado na trilha de auditoria. \
                    Escopo exigido: `transactions:review`.""")
    @ApiResponse(responseCode = "200", description = "Transação decidida",
            content = @Content(schema = @Schema(implementation = TransactionResponseDTO.class)))
    @ApiResponse(responseCode = "400", description = "Decisão ausente ou inválida",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Transação inexistente",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Transação já decidida ou conflito de concorrência",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping("/{id}/review")
    public TransactionResponseDTO review(
            @Parameter(description = "Id da transação em análise", example = "492bc5a8-4991-49a7-8008-7d5090ad1805")
            @PathVariable UUID id,
            @Valid @RequestBody ReviewRequestDTO request,
            @Parameter(hidden = true) Authentication analyst) {
        // getName() é o "sub" do token: quem decidiu fica gravado na trilha de auditoria
        return service.review(id, request.decision().toStatus(), analyst.getName());
    }

    /** Lista transações por status, paginadas, das mais antigas para as mais novas. */
    @Operation(summary = "Lista transações por status (fila do analista)",
            description = """
                    Com `status=UNDER_ANALYSIS`, é a **fila de revisão manual**: as transações que esperam há mais \
                    tempo vêm primeiro. Paginada: `page` a partir de 0 e `size` de 1 a 100 (padrão 20).

                    Escopo exigido: `transactions:read`.""")
    @ApiResponse(responseCode = "200", description = "Página de transações")
    @ApiResponse(responseCode = "400", description = "Status ausente ou inválido, ou paginação fora dos limites",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping
    public PageResponseDTO<TransactionResponseDTO> findByStatus(
            @Parameter(description = "Status das transações", example = "UNDER_ANALYSIS")
            @RequestParam(name = "status") TransactionStatus status,
            @Parameter(description = "Página, a partir de 0", example = "0")
            @RequestParam(name = "page", defaultValue = "0")
            @Min(value = 0, message = "page deve ser 0 ou maior") int page,
            @Parameter(description = "Itens por página (1 a 100)", example = "20")
            @RequestParam(name = "size", defaultValue = "20")
            @Min(value = 1, message = "size deve estar entre 1 e 100")
            @Max(value = MAX_PAGE_SIZE, message = "size deve estar entre 1 e 100") int size) {
        return service.findByStatus(status, page, size);
    }

    /** Trilha de auditoria: cada decisão tomada sobre a transação, em ordem cronológica. */
    @Operation(summary = "Trilha de auditoria de uma transação",
            description = """
                    Todas as decisões tomadas sobre a transação, em ordem cronológica: regras duras, IA, fallback \
                    da IA e revisão manual. Cada item traz a fonte, o status resultante e os códigos de motivo; a \
                    nota e o nível de risco aparecem nas decisões da IA, e `decidedBy` (o analista) nas revisões \
                    manuais.

                    Escopo exigido: `transactions:audit`.""")
    @ApiResponse(responseCode = "200", description = "Trilha de auditoria",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = AuditEntryDTO.class))))
    @ApiResponse(responseCode = "400", description = "O id não é um UUID",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Transação inexistente",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}/audit")
    public List<AuditEntryDTO> auditTrail(
            @Parameter(description = "Id da transação", example = "7b0ad6d4-a3cd-4f51-b400-64f4e9e8962d")
            @PathVariable UUID id) {
        return service.auditTrail(id);
    }

    /** Consulta o estado atual de uma transação. {@code 404} se não existir. */
    @Operation(summary = "Consulta uma transação",
            description = "Devolve o estado atual, incluindo a nota de risco (`riskScore`) quando a IA pontuou. "
                    + "Escopo exigido: `transactions:read`.")
    @ApiResponse(responseCode = "200", description = "Transação encontrada")
    @ApiResponse(responseCode = "400", description = "O id não é um UUID",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Transação inexistente",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}")
    public TransactionResponseDTO findById(
            @Parameter(description = "Id da transação", example = "7b0ad6d4-a3cd-4f51-b400-64f4e9e8962d")
            @PathVariable UUID id) {
        return service.findById(id);
    }
}
