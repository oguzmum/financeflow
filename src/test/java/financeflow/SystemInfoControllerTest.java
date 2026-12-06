package financeflow;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ledger.CaptureSettings;
import financeflow.ledger.domain.CaptureState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {SystemInfoController.class, SpaForwardingController.class})
@Import(BackupStatusReader.class)
class SystemInfoControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CaptureSettings capture;

    @BeforeEach
    void captureOff() {
        when(capture.state()).thenReturn(CaptureState.off());
    }

    @Test
    void returnsSystemInfo() throws Exception {
        mvc.perform(get("/api/system/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("FinanceFlow"))
                .andExpect(jsonPath("$.capture.enabled").value(false))
                .andExpect(jsonPath("$.capture.enabledSince").doesNotExist());
    }

    @Test
    void backupStatusIsOffWithoutADumpDirectory() throws Exception {
        mvc.perform(get("/api/system/backup"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("off"))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    void forwardsClientSideRoutesToTheSpa() throws Exception {
        mvc.perform(get("/buchungen")).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/konten/42")).andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void staticAssetsAreNotForwardedToTheSpa() throws Exception {
        // Vite puts JS, CSS and fonts under /assets; answering them with index.html leaves a blank page
        mvc.perform(get("/assets/index-abc123.js")).andExpect(forwardedUrl(null));
        mvc.perform(get("/assets/fonts/plex.woff2")).andExpect(forwardedUrl(null));
    }

    @Test
    void unknownApiPathsAreNotForwardedToTheSpa() throws Exception {
        mvc.perform(get("/api/does-not-exist")).andExpect(status().isNotFound());
    }
}
