package financeflow.reporting.web;

import financeflow.reporting.BalanceGroup;
import financeflow.reporting.BalanceHistory;
import financeflow.reporting.BalanceHistoryReport;
import financeflow.reporting.InvalidBalanceHistoryRequest;
import financeflow.reporting.Scope;
import financeflow.reporting.TrendRange;
import generated.financeflow.api.BalanceHistoryApi;
import generated.financeflow.api.model.AccountKind;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.BalanceHistoryAccount;
import generated.financeflow.api.model.BalanceHistoryMonth;
import generated.financeflow.api.model.ProjectionGroup;
import java.util.Locale;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Balance history (WP-43, FR-OV-4): the view model of {@link BalanceHistoryReport} mapped onto the contract. */
@RestController
@RequestMapping("/api")
class BalanceHistoryController implements BalanceHistoryApi {

    private final BalanceHistoryReport history;

    BalanceHistoryController(BalanceHistoryReport history) {
        this.history = history;
    }

    @Override
    public generated.financeflow.api.model.BalanceHistory getBalanceHistory(
            Long account,
            ProjectionGroup group,
            generated.financeflow.api.model.Scope scope,
            generated.financeflow.api.model.TrendRange range) {
        if (account != null && group != null) {
            throw badRequest("Entweder ein Konto oder eine Summe, nicht beides.", null);
        }
        if (account == null && group == null) {
            throw badRequest("Ein Konto oder eine Summe angeben.", null);
        }
        TrendRange r = range(range);
        BalanceHistory h = answer(() -> account != null
                ? history.forAccount(account, r)
                : history.forGroup(
                        BalanceGroup.valueOf(group.getValue().toUpperCase(Locale.ROOT)),
                        scope == null
                                ? Scope.PRIVATE
                                : Scope.valueOf(scope.getValue().toUpperCase(Locale.ROOT)),
                        r));
        return toApi(h);
    }

    private static generated.financeflow.api.model.BalanceHistory toApi(BalanceHistory h) {
        generated.financeflow.api.model.BalanceHistory body = new generated.financeflow.api.model.BalanceHistory(
                generated.financeflow.api.model.Scope.fromValue(h.scope().name().toLowerCase(Locale.ROOT)),
                switch (h.range()) {
                    case LAST_12_MONTHS -> generated.financeflow.api.model.TrendRange._12M;
                    case LAST_5_YEARS -> generated.financeflow.api.model.TrendRange._5Y;
                    case ALL -> generated.financeflow.api.model.TrendRange.ALL;
                },
                h.today(),
                h.months().stream().map(BalanceHistoryController::month).toList(),
                h.hasCorrections(),
                h.accounts().stream().map(BalanceHistoryController::account).toList(),
                h.accounts().stream().anyMatch(BalanceHistory.Account::brokerage) && !h.hasMarketValue(),
                h.hasMarketValue());
        if (h.account() != null) {
            body.setAccount(new AccountRef(h.account().id(), h.account().name()));
        }
        if (h.group() != null) {
            body.setGroup(ProjectionGroup.fromValue(h.group().name().toLowerCase(Locale.ROOT)));
        }
        if (h.openingDate() != null) {
            body.setOpeningDate(h.openingDate());
            body.setOpeningBalance(h.openingBalance().cents());
            if (h.openingLiquid() != null) {
                body.setOpeningLiquid(h.openingLiquid().cents());
                body.setOpeningBrokerage(h.openingBrokerage().cents());
            }
            if (h.openingMarketValue() != null) {
                body.setOpeningMarketValue(h.openingMarketValue().cents());
            }
            if (h.openingBrokerageMarketValue() != null) {
                body.setOpeningBrokerageMarketValue(
                        h.openingBrokerageMarketValue().cents());
            }
        }
        return body;
    }

    private static BalanceHistoryMonth month(BalanceHistory.Month m) {
        BalanceHistoryMonth row = new BalanceHistoryMonth(
                m.month().getYear(),
                m.month().getMonthValue(),
                m.to(),
                m.inflows().cents(),
                m.outflows().cents(),
                m.corrections().cents(),
                m.endBalance().cents(),
                m.change().cents(),
                m.current());
        if (m.liquid() != null) {
            row.setLiquid(m.liquid().cents());
            row.setBrokerage(m.brokerage().cents());
        }
        if (m.marketValue() != null) {
            row.setMarketValue(m.marketValue().cents());
            row.setValuationDate(m.valuationDate());
            row.setCarriedForward(m.carriedForward());
        }
        if (m.brokerageMarketValue() != null) {
            row.setBrokerageMarketValue(m.brokerageMarketValue().cents());
        }
        return row;
    }

    private static BalanceHistoryAccount account(BalanceHistory.Account a) {
        BalanceHistoryAccount result =
                new BalanceHistoryAccount(new AccountRef(a.id(), a.name()), AccountKind.fromValue(a.kind()));
        result.setParentId(a.parentId());
        result.setClosedOn(a.closedOn());
        return result;
    }

    private static TrendRange range(generated.financeflow.api.model.TrendRange range) {
        if (range == null) {
            return TrendRange.LAST_12_MONTHS;
        }
        return switch (range) {
            case _12M -> TrendRange.LAST_12_MONTHS;
            case _5Y -> TrendRange.LAST_5_YEARS;
            case ALL -> TrendRange.ALL;
        };
    }

    private static <T> T answer(Supplier<T> query) {
        try {
            return query.get();
        } catch (InvalidBalanceHistoryRequest e) {
            throw badRequest(e.getMessage(), e);
        }
    }

    private static ErrorResponseException badRequest(String detail, Throwable cause) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setProperty("code", "VALIDATION");
        return new ErrorResponseException(HttpStatus.BAD_REQUEST, problem, cause);
    }
}
