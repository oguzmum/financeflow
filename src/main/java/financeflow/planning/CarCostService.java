package financeflow.planning;

import financeflow.planning.domain.CarCandidate;
import financeflow.planning.domain.CarCost;
import financeflow.planning.domain.CarCostRepository;
import financeflow.planning.domain.CarCostViolation;
import financeflow.planning.domain.CarCustomField;
import financeflow.planning.domain.CarSettings;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the car cost calculator (WP-47, FR-CAR-1…3): the comparison parameters, the custom fields and the
 * candidate cars are stored; every cost figure is computed on request with the settings of the moment (so changing
 * the standard purchase recalculates every car that uses it). A pure calculator: no bookings, no financings.
 */
@Service
public class CarCostService {

    /** At most this many cars are compared side by side. */
    public static final int MAX_COMPARED = 4;

    private final CarCostRepository repository;

    CarCostService(CarCostRepository repository) {
        this.repository = repository;
    }

    /** A car with its computed costs. */
    public record CostedCar(CarCandidate car, CarCost cost) {}

    /** A custom field with the number of cars that have a value for it. */
    public record FieldUsage(CarCustomField field, int usedBy) {}

    @Transactional(readOnly = true)
    public CarSettings settings() {
        return repository.settings();
    }

    /** Saves the settings; a standard purchase that can't work for a car is rejected. */
    @Transactional
    public CarSettings updateSettings(CarSettings settings) {
        CarSettings checked = settings.checked();
        repository.saveSettings(checked);
        return repository.settings();
    }

    @Transactional(readOnly = true)
    public List<FieldUsage> fields() {
        Map<Long, Integer> usage = repository.fieldUsage();
        return repository.fields().stream()
                .map(f -> new FieldUsage(f, usage.getOrDefault(f.id(), 0)))
                .toList();
    }

    /** Replaces the whole field list; a field left out is deleted with its values. */
    @Transactional
    public List<FieldUsage> replaceFields(List<CarCustomField> fields) {
        Map<Long, CarCustomField> stored = storedFields();
        repository.replaceFields(CarCustomField.check(fields, stored));
        return fields();
    }

    /** @param archived {@code null} = all cars */
    @Transactional(readOnly = true)
    public List<CostedCar> list(Boolean archived) {
        CarSettings settings = repository.settings();
        return repository.candidates(archived).stream()
                .map(car -> new CostedCar(car, CarCost.compute(car, settings)))
                .toList();
    }

    @Transactional(readOnly = true)
    public CostedCar get(long id) {
        CarCandidate car = repository.candidate(id).orElseThrow(() -> CarCostViolation.notFound(id));
        return new CostedCar(car, CarCost.compute(car, repository.settings()));
    }

    /** Costs of an unsaved car (live preview in the form); checked like a save. */
    @Transactional(readOnly = true)
    public CostedCar preview(CarCandidate car) {
        CarCandidate checked = car.checked(storedFields());
        return new CostedCar(checked, CarCost.compute(checked, repository.settings()));
    }

    @Transactional
    public CostedCar create(CarCandidate car) {
        CostedCar checked = preview(car); // rejects a financing that can't work before it is stored
        long id = repository.insert(checked.car());
        return get(id);
    }

    /** Replaces the car incl. extra lines and custom values. */
    @Transactional
    public CostedCar update(long id, CarCandidate car) {
        CostedCar checked = preview(car);
        if (!repository.update(id, checked.car())) {
            throw CarCostViolation.notFound(id);
        }
        return get(id);
    }

    @Transactional
    public void delete(long id) {
        if (!repository.delete(id)) {
            throw CarCostViolation.notFound(id);
        }
    }

    /** A copy with variant + " (Kopie)", not archived. */
    @Transactional
    public CostedCar duplicate(long id) {
        CarCandidate car = repository.candidate(id).orElseThrow(() -> CarCostViolation.notFound(id));
        return get(repository.insert(car.duplicate()));
    }

    /**
     * 1 to {@value #MAX_COMPARED} cars side by side, in the order asked for.
     *
     * @throws CarCostViolation for no or too many ids ({@code 400}) or an unknown one ({@code 404})
     */
    @Transactional(readOnly = true)
    public List<CostedCar> compare(List<Long> ids) {
        List<Long> distinct = new ArrayList<>(new LinkedHashSet<>(ids == null ? List.of() : ids));
        if (distinct.isEmpty() || distinct.size() > MAX_COMPARED) {
            throw new CarCostViolation("ids", "Bitte 1 bis " + MAX_COMPARED + " Autos zum Vergleich wählen.");
        }
        Map<Long, CarCandidate> found = repository.candidates(distinct).stream()
                .collect(Collectors.toMap(CarCandidate::id, Function.identity()));
        CarSettings settings = repository.settings();
        return distinct.stream()
                .map(id -> {
                    CarCandidate car = found.get(id);
                    if (car == null) {
                        throw CarCostViolation.notFound(id);
                    }
                    return new CostedCar(car, CarCost.compute(car, settings));
                })
                .toList();
    }

    private Map<Long, CarCustomField> storedFields() {
        return repository.fields().stream().collect(Collectors.toMap(CarCustomField::id, Function.identity()));
    }
}
