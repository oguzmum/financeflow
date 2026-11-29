package financeflow.planning.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Port for the car cost calculator's tables (WP-47): settings, custom fields, candidates with lines and values. */
public interface CarCostRepository {

    CarSettings settings();

    void saveSettings(CarSettings settings);

    /** In {@code position} order. */
    List<CarCustomField> fields();

    /** Per field id: the number of cars with a value for it. */
    Map<Long, Integer> fieldUsage();

    /** Replaces the whole list; fields missing from it are deleted with their values. */
    void replaceFields(List<CarCustomField> fields);

    /** @param archived {@code null} = all */
    List<CarCandidate> candidates(Boolean archived);

    /** The given cars that exist, in no particular order. */
    List<CarCandidate> candidates(List<Long> ids);

    Optional<CarCandidate> candidate(long id);

    /** Inserts a checked car with its lines and values; returns the new id. */
    long insert(CarCandidate candidate);

    /** Replaces the stored car (incl. lines and values); false if it doesn't exist. */
    boolean update(long id, CarCandidate candidate);

    boolean delete(long id);
}
