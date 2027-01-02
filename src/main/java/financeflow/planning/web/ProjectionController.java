package financeflow.planning.web;

import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.planning.InvalidProjectionRequest;
import financeflow.planning.ProjectionService;
import financeflow.planning.domain.Projection;
import financeflow.planning.domain.ProjectionReport;
import financeflow.planning.domain.UnbookedOccurrence;
import financeflow.planning.domain.VariableSpending;
import generated.financeflow.api.ProjectionApi;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.ProjectionAccount;
import generated.financeflow.api.model.ProjectionGroup;
import generated.financeflow.api.model.ProjectionLow;
import generated.financeflow.api.model.ProjectionMonth;
import generated.financeflow.api.model.ProjectionPlan;
import generated.financeflow.api.model.ProjectionVariable;
import generated.financeflow.api.model.ProjectionVariableAccount;
import generated.financeflow.api.model.Scope;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Balance projection (WP-41, FR-PRJ-1): one account or a sum of accounts, computed on request. */
@RestController
@RequestMapping("/api")
class ProjectionController implements ProjectionApi {

    private static final int DEFAULT_MONTHS = 12;

    private final ProjectionService projections;

    ProjectionController(ProjectionService projections) {
        this.projections = projections;
    }

    @Override
    public generated.financeflow.api.model.Projection getProjection(
            Long account, ProjectionGroup group, Scope scope, Integer months, Boolean variable) {
        int horizon = months == null ? DEFAULT_MONTHS : months;
        boolean withVariable = variable == null || variable;
        if (account != null && group != null) {
            throw badRequest("Entweder ein Konto oder eine Summe, nicht beides.", null);
        }
        if (account == null && group == null) {
            throw badRequest("Ein Konto oder eine Summe angeben.", null);
        }
        ProjectionReport report = answer(() -> account != null
                ? projections.forAccount(account, horizon, withVariable)
                : projections.forGroup(
                        financeflow.planning.domain.ProjectionGroup.valueOf(
                                group.getValue().toUpperCase(Locale.ROOT)),
                        AccountScope.valueOf((scope == null ? Scope.PRIVATE : scope)
                                .getValue()
                                .toUpperCase(Locale.ROOT)),
                        horizon,
                        withVariable));
        return toApi(report, group, scope == null ? Scope.PRIVATE : scope);
    }

    private static generated.financeflow.api.model.Projection toApi(
            ProjectionReport report, ProjectionGroup group, Scope scope) {
        Map<Long, AccountDetails> accounts =
                report.accounts().stream().collect(Collectors.toMap(AccountDetails::id, Function.identity()));
        Projection.Result result = report.projection();
        Projection.Month lowest = result.lowest();

        List<ProjectionMonth> months = new ArrayList<>();
        for (int i = 0; i < result.months().size(); i++) {
            Projection.Month m = result.months().get(i);
            ProjectionMonth row = new ProjectionMonth(
                    m.month().getYear(),
                    m.month().getMonthValue(),
                    m.from(),
                    m.to(),
                    m.inflows().cents(),
                    m.outflows().cents(),
                    m.endBalance().cents(),
                    m.lowestBalance().cents(),
                    m.lowestDate());
            if (report.assumedMonths().contains(m.month())) {
                row.setAssumed(true); // a financing payment under assumed terms (WP-42); absent otherwise
            }
            if (report.liquid() != null) {
                row.setLiquid(report.liquid().months().get(i).endBalance().cents());
                row.setBrokerage(report.brokerage().months().get(i).endBalance().cents());
            }
            months.add(row);
        }

        generated.financeflow.api.model.Projection body = new generated.financeflow.api.model.Projection(
                report.months(),
                result.today(),
                result.startBalance().cents(),
                report.end(),
                result.endBalance().cents(),
                new ProjectionLow(lowest.lowestBalance().cents(), lowest.lowestDate()),
                months,
                variable(report, accounts),
                report.warnings().stream().map(ProjectionController::warning).toList(),
                report.standingOrders(),
                report.futureBookings(),
                report.accounts().stream().map(a -> account(a, report)).toList(),
                !report.accounts().isEmpty()
                        && report.accounts().stream().allMatch(a -> a.kind() == AccountKind.BROKERAGE));
        body.setStartMarketValueAsOf(report.startMarketValueAsOf());
        if (report.plan() != null) {
            body.setPlan(new ProjectionPlan(
                    report.plan().financingId(),
                    RepaymentPlansController.kind(report.plan().scenario()),
                    report.planMainAccountId()));
        }
        if (report.planFailed()) {
            body.setPlanFailed(true);
        }
        if (report.group() == null) {
            AccountDetails only = report.accounts().getFirst();
            body.setAccount(new AccountRef(only.id(), only.name()));
        } else {
            body.setGroup(group);
            body.setScope(scope);
        }
        return body;
    }

    private static ProjectionVariable variable(ProjectionReport report, Map<Long, AccountDetails> accounts) {
        List<VariableSpending> all = report.variable();
        long monthly = all.stream().mapToLong(v -> v.monthly().cents()).sum();
        int months = all.stream().mapToInt(VariableSpending::months).max().orElse(0);
        ProjectionVariable variable = new ProjectionVariable(
                report.variableIncluded(),
                monthly,
                months,
                all.stream()
                        .filter(v -> !v.monthly().isZero())
                        .map(v -> new ProjectionVariableAccount(
                                ref(accounts.get(v.accountId())), v.monthly().cents(), v.months()))
                        .toList());
        all.stream()
                .map(VariableSpending::basisFrom)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .ifPresent(from -> variable.setBasisFrom(from.atDay(1)));
        all.stream()
                .map(VariableSpending::basisTo)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .map(YearMonth::atEndOfMonth)
                .ifPresent(variable::setBasisTo);
        return variable;
    }

    private static ProjectionAccount account(AccountDetails account, ProjectionReport report) {
        Projection.Result own = report.perAccount().getOrDefault(account.id(), report.projection());
        ProjectionAccount result = new ProjectionAccount(
                ref(account),
                generated.financeflow.api.model.AccountKind.fromValue(
                        account.kind().name().toLowerCase(Locale.ROOT)),
                own.startBalance().cents(),
                own.endBalance().cents());
        result.setParentId(account.parentId());
        return result;
    }

    private static generated.financeflow.api.model.UnbookedOccurrence warning(UnbookedOccurrence u) {
        generated.financeflow.api.model.UnbookedOccurrence result =
                new generated.financeflow.api.model.UnbookedOccurrence(
                        u.order().id(),
                        u.order().name(),
                        u.dueDate(),
                        u.amount().cents());
        result.setMessage(u.order().bookingError());
        return result;
    }

    private static AccountRef ref(AccountDetails account) {
        return new AccountRef(account.id(), account.name());
    }

    private static <T> T answer(Supplier<T> query) {
        try {
            return query.get();
        } catch (InvalidProjectionRequest e) {
            throw badRequest(e.getMessage(), e);
        }
    }

    private static ErrorResponseException badRequest(String detail, Throwable cause) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setProperty("code", "VALIDATION");
        return new ErrorResponseException(HttpStatus.BAD_REQUEST, problem, cause);
    }
}
