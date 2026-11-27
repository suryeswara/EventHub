package com.seatreserve.web;

import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.ui.Model;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.NoSuchElementException;

/**
 * Error pages for the server-rendered controllers in this package. The JSON problem
 * responses in {@code GlobalExceptionHandler} only apply to {@code @RestController}
 * classes, so a missing event or reservation shows the HTML error page instead of raw JSON.
 */
@ControllerAdvice(basePackageClasses = WebExceptionHandler.class)
@Slf4j
public class WebExceptionHandler {

    @ExceptionHandler(NoSuchElementException.class)
    public String handleNotFound(NoSuchElementException ex, HttpServletResponse response) {
        log.debug("Page not found: {}", ex.getMessage());
        response.setStatus(HttpStatus.NOT_FOUND.value());
        return "error/404";
    }

    @ExceptionHandler(AccessDeniedException.class)
    public String handleAccessDenied(AccessDeniedException ex, HttpServletResponse response) {
        log.warn("Access denied: {}", ex.getMessage());
        response.setStatus(HttpStatus.FORBIDDEN.value());
        return "error/403";
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public String handleBadRequest(Exception ex, HttpServletResponse response, Model model) {
        log.debug("Bad request: {}", ex.getMessage());
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        model.addAttribute("status", HttpStatus.BAD_REQUEST.value());
        model.addAttribute("headline", "That request didn't look right");
        model.addAttribute("detail", "A value in the form was missing or not in the expected format. Go back and check it.");
        return "error/error";
    }

    @ExceptionHandler(Exception.class)
    public String handleUnexpected(Exception ex, HttpServletResponse response, Model model) {
        log.error("Unhandled error while rendering a page", ex);
        response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        model.addAttribute("status", HttpStatus.INTERNAL_SERVER_ERROR.value());
        return "error/error";
    }
}
