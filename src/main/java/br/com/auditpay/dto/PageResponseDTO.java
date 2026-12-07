package br.com.auditpay.dto;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/**
 * Página de resultados com um formato estável (o JSON do {@code Page} do Spring Data não é um contrato).
 *
 * @param content       itens da página
 * @param page          número da página, a partir de 0
 * @param size          tamanho da página pedido
 * @param totalElements total de itens em todas as páginas
 * @param totalPages    total de páginas
 */
public record PageResponseDTO<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public static <E, T> PageResponseDTO<T> from(Page<E> page, Function<E, T> mapper) {
        return new PageResponseDTO<>(page.getContent().stream().map(mapper).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
