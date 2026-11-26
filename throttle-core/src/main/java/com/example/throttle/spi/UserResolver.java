package com.example.throttle.spi;

import com.example.throttle.model.ThrottleRequest;

import java.util.Optional;

@FunctionalInterface
public interface UserResolver {

    Optional<String> resolve(ThrottleRequest request);
}
