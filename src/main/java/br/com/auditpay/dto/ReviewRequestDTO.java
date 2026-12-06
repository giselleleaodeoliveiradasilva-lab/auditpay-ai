package br.com.auditpay.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Decisão de um analista sobre uma transação em análise.
 * <p>
 * Só aceita um código fechado: sem texto livre, a trilha de auditoria continua só com códigos.
 *
 * @param decision APPROVED ou REJECTED
 */
public record ReviewRequestDTO(
        @Schema(description = "Decisão do analista", example = "APPROVED")
        @NotNull(message = "decision é obrigatório")
        ReviewDecision decision) {
}
