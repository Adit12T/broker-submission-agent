package io.github.adit12t.submission.web;

import io.github.adit12t.submission.intake.InboundEmail.BadEmailException;
import io.github.adit12t.submission.security.Person.LoginTooOldException;
import io.temporal.client.WorkflowServiceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.NoSuchElementException;

@RestControllerAdvice
public class Errors {
    @ExceptionHandler({BadEmailException.class, IllegalArgumentException.class})
    ProblemDetail bad(RuntimeException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()); }

    @ExceptionHandler
    ProblemDetail missing(NoSuchElementException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage()); }

    @ExceptionHandler
    ProblemDetail conflict(SubmissionService.ConflictException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage()); }

    @ExceptionHandler
    ProblemDetail down(WorkflowServiceException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "The workflow service is not available. Try again."); }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> stepUp(LoginTooOldException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"insufficient_user_authentication\", error_description=\"A more recent login is required\", max_age=\"" + e.maxAgeSeconds() + "\"")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, e.getMessage()));
    }
}
