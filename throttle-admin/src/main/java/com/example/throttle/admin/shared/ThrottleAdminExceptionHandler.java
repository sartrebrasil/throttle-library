package com.example.throttle.admin.shared;

import com.example.throttle.http.ThrottleHttp;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages = "com.example.throttle.admin")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ThrottleAdminExceptionHandler {

    @ExceptionHandler(AdminException.class)
    ResponseEntity<ProblemDetail> handleAdmin(AdminException ex) {
        return problem(ex.status(), ex.getMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> handleBadInput(Exception ex) {
        return problem(400, "requisição inválida");
    }

    private static ResponseEntity<ProblemDetail> problem(int status, String message) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), message);
        detail.setTitle(message);
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_TYPE, ThrottleHttp.PROBLEM_JSON)
                .body(detail);
    }
}
