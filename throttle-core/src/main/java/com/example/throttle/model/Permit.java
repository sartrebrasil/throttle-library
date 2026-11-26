package com.example.throttle.model;

/** Vaga de concorrência adquirida; deve ser liberada ao fim da requisição. */
public record Permit(String key, String token) {
}
