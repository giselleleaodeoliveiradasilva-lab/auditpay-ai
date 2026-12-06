package br.com.auditpay.controller;

import br.com.auditpay.dto.TransactionRequestDTO;
import br.com.auditpay.dto.TransactionResponseDTO;
import br.com.auditpay.service.ProcessingResult;
import br.com.auditpay.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

/**
 * Camada HTTP: valida, delega ao serviço e monta a resposta. Sem regra de negócio;
 * erros sobem para o {@code GlobalExceptionHandler}.
 */
@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionController {

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";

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
    @PostMapping
    public ResponseEntity<TransactionResponseDTO> create(
            @Valid @RequestBody TransactionRequestDTO request,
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

    /** Consulta o estado atual de uma transação. {@code 404} se não existir. */
    @GetMapping("/{id}")
    public TransactionResponseDTO findById(@PathVariable UUID id) {
        return service.findById(id);
    }
}