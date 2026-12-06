package financeflow;

import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.LedgerRuleViolation.Rule;
import financeflow.planning.domain.CarCostViolation;
import financeflow.planning.domain.FinancingRuleViolation;
import financeflow.planning.domain.SavingsPlanViolation;
import financeflow.planning.domain.StandingOrderRuleViolation;
import financeflow.planning.domain.WishlistRuleViolation;
import financeflow.portfolio.domain.PortfolioViolation;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every API error as RFC 9457 Problem Details with the contract's extra {@code code} (WP-26): {@code /problems/…} as
 * type, German {@code title}/{@code detail} for the user, {@code errors[]} for field validation.
 *
 * <ul>
 *   <li>{@link LedgerRuleViolation}: {@code 404} for unknown IDs, {@code 409} for conflicts with existing data,
 *       {@code 422} for every other rule; {@code code} is the rule's name, {@code detail} its German message.
 *   <li>{@link SavingsPlanViolation}: {@code 400} with the field in {@code errors[]}.
 *   <li>{@link PortfolioViolation}: {@code 400} with the field in {@code errors[]}, {@code 404} for an unknown depot or
 *       valuation (WP-49).
 *   <li>{@link StandingOrderRuleViolation}, {@link FinancingRuleViolation} and {@link WishlistRuleViolation}: the
 *       same for the planning module's rules.
 *   <li>Spring's own exceptions (malformed JSON, failed bean validation, wrong parameter type, unknown path): the base
 *       class builds the problem, {@link #handleExceptionInternal} adds type, code and German text.
 *   <li>Modules throw {@code ErrorResponseException}s with their own {@code code} (e.g. the import batch state); those
 *       are kept as they are.
 * </ul>
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(LedgerRuleViolation.class)
    ResponseEntity<Object> ruleViolation(LedgerRuleViolation e, WebRequest request) {
        HttpStatus status = statusOf(e.rule());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("code", e.rule().name());
        return handleExceptionInternal(e, problem, new HttpHeaders(), status, request);
    }

    @ExceptionHandler(StandingOrderRuleViolation.class)
    ResponseEntity<Object> standingOrderRuleViolation(StandingOrderRuleViolation e, WebRequest request) {
        HttpStatus status = statusOf(e.rule());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("code", e.rule().name());
        return handleExceptionInternal(e, problem, new HttpHeaders(), status, request);
    }

    /** Financing rules (WP-42): {@code 404} unknown, {@code 409} in use or reused key, {@code 422} every other rule. */
    @ExceptionHandler(FinancingRuleViolation.class)
    ResponseEntity<Object> financingRuleViolation(FinancingRuleViolation e, WebRequest request) {
        HttpStatus status = statusOf(e.rule());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("code", e.rule().name());
        return handleExceptionInternal(e, problem, new HttpHeaders(), status, request);
    }

    /** Savings-plan input errors (WP-46): {@code 400} with the German message as detail and as the field's message. */
    @ExceptionHandler(SavingsPlanViolation.class)
    ResponseEntity<Object> savingsPlanViolation(SavingsPlanViolation e, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setProperty("code", "VALIDATION");
        problem.setProperty("errors", List.of(Map.of("field", e.field(), "message", e.getMessage())));
        return handleExceptionInternal(e, problem, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    /** Car cost input errors (WP-47): {@code 400} with the field in {@code errors[]}, {@code 404} for an unknown car. */
    @ExceptionHandler(CarCostViolation.class)
    ResponseEntity<Object> carCostViolation(CarCostViolation e, WebRequest request) {
        if (e.rule() == CarCostViolation.Rule.CAR_NOT_FOUND) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
            problem.setProperty("code", e.rule().name());
            return handleExceptionInternal(e, problem, new HttpHeaders(), HttpStatus.NOT_FOUND, request);
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setProperty("code", "VALIDATION");
        problem.setProperty("errors", List.of(Map.of("field", e.field(), "message", e.getMessage())));
        return handleExceptionInternal(e, problem, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    /** Portfolio input errors (WP-49): like the savings plan's; {@code 404} for an unknown depot or valuation. */
    @ExceptionHandler(PortfolioViolation.class)
    ResponseEntity<Object> portfolioViolation(PortfolioViolation e, WebRequest request) {
        HttpStatus status = e.notFound() ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("code", e.notFound() ? "NOT_FOUND" : "VALIDATION");
        if (!e.notFound()) {
            problem.setProperty("errors", List.of(Map.of("field", e.field(), "message", e.getMessage())));
        }
        return handleExceptionInternal(e, problem, new HttpHeaders(), status, request);
    }

    /** Wishlist rules (WP-48): {@code 404} for an unknown wish, {@code 422} for every other rule. */
    @ExceptionHandler(WishlistRuleViolation.class)
    ResponseEntity<Object> wishlistViolation(WishlistRuleViolation e, WebRequest request) {
        HttpStatus status = e.rule() == WishlistRuleViolation.Rule.WISH_NOT_FOUND
                ? HttpStatus.NOT_FOUND
                : HttpStatus.UNPROCESSABLE_CONTENT;
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("code", e.rule().name());
        return handleExceptionInternal(e, problem, new HttpHeaders(), status, request);
    }

    /** Parameter constraints of the generated {@code @Validated} interfaces (e.g. {@code limit=0}). */
    @ExceptionHandler(jakarta.validation.ConstraintViolationException.class)
    ResponseEntity<Object> parameterViolation(jakarta.validation.ConstraintViolationException e, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Die Anfrage ist ungültig.");
        problem.setProperty("code", "VALIDATION");
        problem.setProperty(
                "errors",
                e.getConstraintViolations().stream()
                        .map(v -> Map.of("field", lastNode(v.getPropertyPath().toString()), "message", v.getMessage()))
                        .toList());
        return handleExceptionInternal(e, problem, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    /** {@code listBookings.limit} → {@code limit} */
    private static String lastNode(String path) {
        return path.substring(path.lastIndexOf('.') + 1);
    }

    /** A constraint the code didn't check first, e.g. a concurrent change between check and write. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Object> constraintViolation(DataIntegrityViolationException e, WebRequest request) {
        LOG.warn("constraint violation not caught by a rule check", e);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                "Die Daten haben sich gerade geändert. Bitte neu laden und noch einmal versuchen.");
        problem.setProperty("code", "CONFLICT");
        return handleExceptionInternal(e, problem, new HttpHeaders(), HttpStatus.CONFLICT, request);
    }

    /** Anything else. Spring picks the most specific handler, so the base class's own handlers still win. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e, WebRequest request) {
        LOG.error("unexpected error", e);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, "Da ist etwas schiefgelaufen.");
        problem.setProperty("code", "INTERNAL");
        return handleExceptionInternal(e, problem, new HttpHeaders(), status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = e.getBody();
        problem.setProperty(
                "errors",
                e.getBindingResult().getFieldErrors().stream()
                        .map(ApiExceptionHandler::fieldError)
                        .toList());
        return handleExceptionInternal(e, problem, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = e.getBody();
        problem.setProperty(
                "errors",
                e.getParameterValidationResults().stream()
                        .flatMap(r -> r.getResolvableErrors().stream()
                                .map(err -> Map.of(
                                        "field", r.getMethodParameter().getParameterName(),
                                        "message", String.valueOf(err.getDefaultMessage()))))
                        .toList());
        return handleExceptionInternal(e, problem, headers, status, request);
    }

    /** Every problem passes here: adds type, German title, code and instance where they are still missing. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (body == null && e instanceof org.springframework.web.ErrorResponse errorResponse) {
            // some base-class handlers pass null and let the superclass build the body; build it here to enrich it
            body = errorResponse.getBody();
        }
        if (body instanceof ProblemDetail problem) {
            int code = status.value();
            Map<String, Object> props = problem.getProperties() == null ? Map.of() : problem.getProperties();
            if (!props.containsKey("code")) {
                problem.setProperty("code", defaultCode(code));
                if (code == 400) {
                    problem.setDetail("Die Anfrage ist ungültig.");
                } else if (code == 404) {
                    problem.setDetail("Gibt es nicht.");
                }
            }
            problem.setType(URI.create(typeOf(code)));
            problem.setTitle(titleOf(code));
            if (problem.getInstance() == null && request instanceof ServletWebRequest web) {
                problem.setInstance(URI.create(web.getRequest().getRequestURI()));
            }
        }
        return super.handleExceptionInternal(e, body, headers, status, request);
    }

    static HttpStatus statusOf(Rule rule) {
        return switch (rule) {
            case BOOKING_NOT_FOUND, ACCOUNT_NOT_FOUND, CATEGORY_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CAPTURE_KEY_REUSED, ACCOUNT_IN_USE, CATEGORY_IN_USE, CATEGORY_CHANGED, CAPTURE_DISABLED ->
                HttpStatus.CONFLICT;
            default -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
    }

    static HttpStatus statusOf(StandingOrderRuleViolation.Rule rule) {
        return switch (rule) {
            case STANDING_ORDER_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case STANDING_ORDER_IN_USE, CAPTURE_KEY_REUSED -> HttpStatus.CONFLICT;
            case STANDING_ORDER_INVALID, OCCURRENCE_INVALID -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
    }

    static HttpStatus statusOf(FinancingRuleViolation.Rule rule) {
        return switch (rule) {
            case FINANCING_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case FINANCING_IN_USE, CAPTURE_KEY_REUSED -> HttpStatus.CONFLICT;
            case FINANCING_INVALID, INSTALLMENT_TOO_LOW, PAYMENT_INVALID -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
    }

    private static String defaultCode(int status) {
        return switch (status) {
            case 400 -> "VALIDATION";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            default -> "HTTP_" + status;
        };
    }

    private static String typeOf(int status) {
        return switch (status) {
            case 400 -> "/problems/validation";
            case 404 -> "/problems/not-found";
            case 409 -> "/problems/conflict";
            case 422 -> "/problems/rule-violation";
            default -> "about:blank";
        };
    }

    private static String titleOf(int status) {
        return switch (status) {
            case 400 -> "Ungültige Anfrage";
            case 404 -> "Nicht gefunden";
            case 409 -> "Konflikt";
            case 422 -> "Regel verletzt";
            case 500 -> "Interner Fehler";
            default -> HttpStatus.valueOf(status).getReasonPhrase();
        };
    }

    private static Map<String, String> fieldError(FieldError error) {
        return Map.of("field", error.getField(), "message", String.valueOf(error.getDefaultMessage()));
    }
}
