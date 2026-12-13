package dev.usagebilling;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class BadRequest extends ResponseStatusException {
    BadRequest(String reason) {
        super(HttpStatus.BAD_REQUEST, reason);
    }
}
