package financeflow;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the React SPA (ADR-0006): client-side routes like {@code /buchungen} are answered with {@code index.html}.
 * Not matched: a first segment with a dot (static files like {@code /favicon.ico}), {@code /api/**},
 * {@code /actuator/**} and {@code /assets/**} (Vite's build output: JS, CSS, fonts). The {@code /**} part can't
 * exclude dots in deeper segments, so every folder of static files must be listed here.
 */
@Controller
class SpaForwardingController {

    @GetMapping({"/{path:^(?!api$|actuator$|assets$)[^.]*}", "/{path:^(?!api$|actuator$|assets$)[^.]*}/**"})
    String forwardToIndex() {
        return "forward:/index.html";
    }
}
