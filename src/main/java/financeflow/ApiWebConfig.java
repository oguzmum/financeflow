package financeflow;

import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.CostType;
import generated.financeflow.api.model.FinancingPaymentKind;
import generated.financeflow.api.model.ProjectionGroup;
import generated.financeflow.api.model.ReportKind;
import generated.financeflow.api.model.Scope;
import generated.financeflow.api.model.TrendRange;
import generated.financeflow.api.model.WishStatus;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Query and path parameters use the contract's lower-case enum values ({@code ?scope=private}). Spring's default
 * conversion would call {@code valueOf("private")}; these converters use the generated {@code fromValue}. An unknown
 * value ends up as a {@code 400}.
 */
@Configuration
class ApiWebConfig implements WebMvcConfigurer {

    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(String.class, Scope.class, Scope::fromValue);
        registry.addConverter(String.class, ReportKind.class, ReportKind::fromValue);
        registry.addConverter(String.class, CostType.class, CostType::fromValue);
        registry.addConverter(String.class, BookingKind.class, BookingKind::fromValue);
        registry.addConverter(String.class, TrendRange.class, TrendRange::fromValue);
        registry.addConverter(String.class, WishStatus.class, WishStatus::fromValue);
        registry.addConverter(String.class, ProjectionGroup.class, ProjectionGroup::fromValue);
        registry.addConverter(String.class, FinancingPaymentKind.class, FinancingPaymentKind::fromValue);
    }
}
