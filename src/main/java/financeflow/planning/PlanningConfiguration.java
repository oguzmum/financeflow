package financeflow.planning;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on Spring's scheduler for the daily {@link BookingGenerator} run. */
@Configuration
@EnableScheduling
class PlanningConfiguration {}
