package br.com.auditpay.dto;

import br.com.auditpay.domain.model.TransactionType;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Payload de criação de transação.
 *
 * @param payerId         identificador de quem paga
 * @param payeeId         identificador de quem recebe (deve ser diferente do pagador)
 * @param amount          valor positivo, com até 17 dígitos inteiros e 2 casas decimais
 * @param transactionType meio de pagamento
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record TransactionRequestDTO(

        @NotNull(message = "payerId é obrigatório")
        UUID payerId,

        @NotNull(message = "payeeId é obrigatório")
        UUID payeeId,

        @NotNull(message = "amount é obrigatório")
        @Positive(message = "amount deve ser maior que zero")
        @Digits(integer = 17, fraction = 2, message = "amount aceita até 17 dígitos inteiros e 2 casas decimais")
        BigDecimal amount,

        @NotNull(message = "transactionType é obrigatório")
        TransactionType transactionType
) {

    /**
     * Regra entre campos: pagador e recebedor não podem ser a mesma parte.
     *
     * Nulos são ignorados aqui para que o {@code @NotNull} de cada campo reporte o problema.
     */
    @JsonIgnore
    @AssertTrue(message = "payerId e payeeId devem ser diferentes")
    public boolean isDistinctParties() {
        return payerId == null || payeeId == null || !payerId.equals(payeeId);
    }
}