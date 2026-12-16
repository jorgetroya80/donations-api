package com.example.donations.infrastructure.error

import com.example.donations.infrastructure.events.AuthorizationFailed
import com.example.donations.infrastructure.events.EventLogger
import com.example.donations.infrastructure.events.RequestIdFilter
import com.example.donations.infrastructure.events.UnexpectedError
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.ConstraintViolationException
import org.hibernate.exception.ConstraintViolationException.ConstraintKind
import org.hibernate.exception.ConstraintViolationException as HibernateConstraintViolationException
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler(
    private val eventLogger: EventLogger,
) {

    private val log = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(ex: MethodArgumentNotValidException): ProblemDetail {
        val fields = ex.bindingResult.fieldErrors.associate { it.field to (it.defaultMessage ?: "invalid") }
        return problem(HttpStatus.BAD_REQUEST, "Validation failed", fields)
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolation(ex: ConstraintViolationException): ProblemDetail {
        val fields = ex.constraintViolations.associate { violation ->
            val path = violation.propertyPath.toString()
            val field = path.substringAfterLast('.')
            field to (violation.message ?: "invalid")
        }
        return problem(HttpStatus.BAD_REQUEST, "Validation failed", fields)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadable(ex: HttpMessageNotReadableException): ProblemDetail =
        problem(HttpStatus.BAD_REQUEST, "Malformed request body")

    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(ex: AccessDeniedException, request: HttpServletRequest): ProblemDetail {
        // Unauthenticated callers are rejected with a 401 before reaching a
        // handler, so the fallback is all but unreachable; it uses Spring's own
        // principal name so the value is still correct if it ever fires.
        val userid = SecurityContextHolder.getContext().authentication?.name
            ?: EventLogger.ANONYMOUS_PRINCIPAL
        eventLogger.emit(AuthorizationFailed(userid, request.requestURI))
        return problem(HttpStatus.FORBIDDEN, "Access denied")
    }

    @ExceptionHandler(AuthenticationException::class)
    fun handleAuthentication(ex: AuthenticationException): ProblemDetail =
        problem(HttpStatus.UNAUTHORIZED, "Authentication required")

    @ExceptionHandler(NotFoundException::class, NoSuchElementException::class)
    fun handleNotFound(ex: RuntimeException): ProblemDetail =
        problem(HttpStatus.NOT_FOUND, ex.message ?: "Resource not found")

    @ExceptionHandler(IllegalStateException::class)
    fun handleIllegalState(ex: IllegalStateException): ProblemDetail =
        problem(HttpStatus.CONFLICT, ex.message ?: "Conflict")

    // Backstop for the service-level existence checks: a concurrent request can pass the
    // check and then hit a unique constraint. Only unique violations are conflicts; other
    // integrity errors (e.g. numeric overflow) stay 500. The detail stays generic so no SQL,
    // constraint name or submitted value reaches the caller.
    @ExceptionHandler(DataIntegrityViolationException::class)
    fun handleDataIntegrityViolation(ex: DataIntegrityViolationException, request: HttpServletRequest): ProblemDetail {
        val constraintKind = (ex.cause as? HibernateConstraintViolationException)?.kind
        return if (constraintKind == ConstraintKind.UNIQUE) {
            problem(HttpStatus.CONFLICT, "Request conflicts with existing data")
        } else {
            handleAll(ex, request)
        }
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgument(ex: IllegalArgumentException): ProblemDetail =
        problem(HttpStatus.BAD_REQUEST, ex.message ?: "Bad request")

    @ExceptionHandler(Exception::class)
    fun handleAll(ex: Exception, request: HttpServletRequest): ProblemDetail {
        log.error("Unexpected error", ex)
        eventLogger.emit(UnexpectedError(ex.javaClass.name, request.requestURI))
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error")
    }

    private fun problem(
        status: HttpStatus,
        detail: String,
        fields: Map<String, String>? = null,
    ): ProblemDetail {
        val problemDetail = ProblemDetail.forStatusAndDetail(status, detail)
        problemDetail.title = status.reasonPhrase
        if (fields != null) {
            problemDetail.setProperty("fields", fields)
        }
        // Extension property, per ADR-004's pattern: gives the caller the one
        // value needed to recover every event from their failed request.
        MDC.get(RequestIdFilter.REQUEST_ID)?.let { problemDetail.setProperty("requestId", it) }
        return problemDetail
    }
}
