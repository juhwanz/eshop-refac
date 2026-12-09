package com.project.eshop_refact.global.exception;

import com.project.eshop_refact.global.common.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.sql.SQLException;
import java.util.stream.Collectors;

/**
 * 전역 예외 처리기
 * 애플리케이션 전반에서 발생하는 예외를 가로채어, 클라이언트에게 일관된 형식(ErrorResponse)의 에러 응답을 반환합니다.
 * 로그에는 요청 값이나 예외 메시지 원문 대신 진단에 필요한 유형과 이름만 남겨 비밀번호·토큰 노출을 막습니다.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // MySQL·MariaDB의 유일 키 중복 오류 코드입니다.
    private static final int MARIADB_DUPLICATE_ENTRY = 1062;
    // MariaDB REPEATABLE READ에서 읽은 뒤 다른 트랜잭션이 바꾼 행을 쓰려 할 때의 오류 코드입니다.
    private static final int MARIADB_RECORD_CHANGED_SINCE_LAST_READ = 1020;

    /**
     * 커스텀 비즈니스 예외 처리
     * 예측 가능한 클라이언트의 잘못된 요청이므로 WARN 레벨로 로깅합니다.
     */
    @ExceptionHandler(BusinessException.class)
    protected ResponseEntity<ErrorResponse> handleBusinessException(BusinessException e){
        log.warn("Business Exception : {}", e.getErrorCode());

        ErrorCode errorCode = e.getErrorCode();

        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    /**
     * DTO 유효성 검증 실패 예외 처리
     * @Valid 어노테이션에 의해 발생하는 에러 메시지 중 첫 번째를 추출하여 반환합니다.
     * 예외 메시지에는 거부된 입력값이 포함되므로 로그에는 필드명과 검증 코드만 남깁니다.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    protected ResponseEntity<ErrorResponse> handleValidationException(MethodArgumentNotValidException e){
        String failedFields = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ":" + error.getCode())
                .collect(Collectors.joining(", "));
        log.warn("Validation Exception : [{}]", failedFields);

        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = (fieldError != null) ? fieldError.getDefaultMessage() : "잘못된 요청입니다.";

        ErrorCode errorCode = ErrorCode.INVALID_INPUT_VALUE;

        return new ResponseEntity<>(ErrorResponse.of(errorCode,message), errorCode.getHttpStatus());
    }

    /**
     * 필수 요청 헤더 누락
     * 헤더 이름만 응답과 로그에 포함하고 값은 다루지 않습니다.
     */
    @ExceptionHandler(MissingRequestHeaderException.class)
    protected ResponseEntity<ErrorResponse> handleMissingRequestHeader(MissingRequestHeaderException e) {
        log.warn("Missing Request Header : {}", e.getHeaderName());
        ErrorCode errorCode = ErrorCode.INVALID_INPUT_VALUE;
        return new ResponseEntity<>(
                ErrorResponse.of(errorCode, "필수 요청 헤더가 없습니다: " + e.getHeaderName()),
                errorCode.getHttpStatus()
        );
    }

    /**
     * 필수 파라미터 누락, 읽을 수 없는 요청 본문, 타입 불일치 등 요청 형식 오류
     */
    @ExceptionHandler({
            ServletRequestBindingException.class,
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class
    })
    protected ResponseEntity<ErrorResponse> handleMalformedRequest(Exception e) {
        log.warn("Malformed Request : {}", e.getClass().getSimpleName());
        ErrorCode errorCode = ErrorCode.INVALID_INPUT_VALUE;
        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    /**
     * 지원하지 않는 HTTP 메서드 요청을 405 응답으로 변환합니다.
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    protected ResponseEntity<ErrorResponse> handleMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        log.warn("HTTP Method Not Supported : {}", e.getMethod());

        ErrorCode errorCode = ErrorCode.METHOD_NOT_ALLOWED;
        ResponseEntity.BodyBuilder response = ResponseEntity.status(errorCode.getHttpStatus());
        if (e.getSupportedHttpMethods() != null) {
            response.allow(e.getSupportedHttpMethods().toArray(HttpMethod[]::new));
        }

        return response.body(ErrorResponse.of(errorCode));
    }

    /**
     * 낙관적 버전 충돌
     * 같은 상품을 다른 요청이 먼저 변경했으므로 최신 상태로 다시 시도하도록 409를 반환합니다.
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    protected ResponseEntity<ErrorResponse> handleOptimisticLockingFailure(OptimisticLockingFailureException e) {
        log.warn("Concurrent Update Conflict : {}", e.getClass().getSimpleName());
        ErrorCode errorCode = ErrorCode.CONCURRENT_UPDATE;
        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    /**
     * 락 획득 실패
     * MariaDB가 오래된 행 쓰기를 거부한 경우(1020)는 버전 충돌과 같은 의미이므로 409로 응답합니다.
     * 그 밖의 락 대기 시간 초과는 일시적인 혼잡이므로 기존 락 획득 실패와 같은 503으로 응답합니다.
     */
    @ExceptionHandler(CannotAcquireLockException.class)
    protected ResponseEntity<ErrorResponse> handleCannotAcquireLock(CannotAcquireLockException e) {
        boolean staleWrite = hasSqlErrorCode(e, MARIADB_RECORD_CHANGED_SINCE_LAST_READ);
        log.warn("Cannot Acquire Lock : staleWrite={}", staleWrite);
        ErrorCode errorCode = staleWrite ? ErrorCode.CONCURRENT_UPDATE : ErrorCode.LOCK_ACQUISITION_FAILED;
        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    @ExceptionHandler(JpaSystemException.class)
    protected ResponseEntity<ErrorResponse> handleJpaSystemException(JpaSystemException e) {
        if (hasSqlErrorCode(e, MARIADB_RECORD_CHANGED_SINCE_LAST_READ)) {
            log.warn("Concurrent Update Conflict : MariaDB rejected a stale write");
            ErrorCode errorCode = ErrorCode.CONCURRENT_UPDATE;
            return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
        }
        return handleException(e);
    }

    /**
     * 데이터베이스 무결성 위반 예외 처리
     * 유일 제약 위반만 중복 데이터로 응답하고 CHECK 등 나머지 제약 위반은 일반 제약 충돌로 구분합니다.
     * 예외 메시지에는 SQL과 입력값이 포함될 수 있으므로 로그에는 제약 이름만 남깁니다.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    protected ResponseEntity<ErrorResponse> handleDataIntegrityViolationException(DataIntegrityViolationException e) {
        ConstraintViolationException violation = findConstraintViolation(e);
        log.warn("Data Integrity Violation : constraint={}",
                violation != null ? violation.getConstraintName() : "unknown");

        ErrorCode errorCode = isUniqueViolation(e, violation)
                ? ErrorCode.DUPLICATE_RESOURCE
                : ErrorCode.DATA_INTEGRITY_VIOLATION;

        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    /**
     * 잘못된 인자 값 예외 처리
     * 도메인 계층 등에서 던져진 구체적인 예외 메시지를 그대로 클라이언트에게 전달합니다.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    protected ResponseEntity<ErrorResponse> handleIllegalArgumentException(IllegalArgumentException e) {
        log.warn("Illegal Argument Exception : {}", e.getMessage());
        ErrorCode errorCode = ErrorCode.INVALID_INPUT_VALUE;
        return new ResponseEntity<>(ErrorResponse.of(errorCode, e.getMessage()), errorCode.getHttpStatus());
    }

    /**
     * 객체 상태 위반 예외 처리
     * 서버 내부 상태를 설명하는 메시지이므로 응답에는 고정 메시지만 반환합니다.
     */
    @ExceptionHandler(IllegalStateException.class)
    protected ResponseEntity<ErrorResponse> handleIllegalStateException(IllegalStateException e) {
        log.error("Illegal State Exception : ", e);
        ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;
        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    /**
     * 최상위 예외 처리 (Catch-all)
     * 위에서 핸들링하지 못한 예측 불가능한 서버 내부 오류를 처리합니다.
     * 장애 원인 파악을 위해 전체 스택 트레이스를 ERROR 레벨로 남깁니다.
     */
    @ExceptionHandler(Exception.class)
    protected ResponseEntity<ErrorResponse> handleException(Exception e) {
        log.error("Internal Server Error : ", e); // 서버 내부 에러는 error 레벨로 전체 스택 트레이스 로깅

        ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;

        return new ResponseEntity<>(ErrorResponse.of(errorCode), errorCode.getHttpStatus());
    }

    private ConstraintViolationException findConstraintViolation(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation;
            }
        }
        return null;
    }

    private boolean isUniqueViolation(Throwable exception, ConstraintViolationException violation) {
        if (violation != null && violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE) {
            return true;
        }
        return hasSqlErrorCode(exception, MARIADB_DUPLICATE_ENTRY);
    }

    private boolean hasSqlErrorCode(Throwable exception, int errorCode) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException && sqlException.getErrorCode() == errorCode) {
                return true;
            }
        }
        return false;
    }
}
