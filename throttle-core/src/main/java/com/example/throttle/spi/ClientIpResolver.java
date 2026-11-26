package com.example.throttle.spi;

import com.example.throttle.model.ThrottleRequest;

@FunctionalInterface
public interface ClientIpResolver {

    /** IP do cliente final, ou null se não for possível determinar. */
    String resolve(ThrottleRequest request);
}
