package com.deividnn.lc4jpf.chat.service;

/**
 * Exceção de domínio lançada quando uma operação HTTP ou de streaming contra o servidor Ollama falha.
 */
public class OllamaServiceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Código HTTP retornado pelo Ollama quando aplicável, ou {@code -1} em falhas de rede/parsing. */
    private final int statusCode;

    /**
     * Cria uma exceção sem código HTTP associado (ex.: falha de rede, timeout ou JSON inválido).
     *
     * @param message Mensagem descritiva do erro.
     * @param cause   Causa original.
     */
    public OllamaServiceException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = -1;
    }

    /**
     * Cria uma exceção associada a um status HTTP retornado pelo servidor Ollama.
     *
     * @param message    Mensagem descritiva do erro.
     * @param statusCode Código de status HTTP (ex.: 404, 500).
     */
    public OllamaServiceException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    /**
     * Retorna o código de status HTTP associado ao erro, ou {@code -1} quando não aplicável.
     *
     * @return Código HTTP ou {@code -1}.
     */
    public int getStatusCode() {
        return statusCode;
    }
}
