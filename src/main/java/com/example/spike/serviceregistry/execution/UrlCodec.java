package com.example.spike.serviceregistry.execution;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.springframework.stereotype.Component;

/** URL-encodes path segments, query values and form fields. */
@Component
public class UrlCodec {

    public String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
