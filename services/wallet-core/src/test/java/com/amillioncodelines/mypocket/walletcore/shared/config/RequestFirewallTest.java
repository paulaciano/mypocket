package com.amillioncodelines.mypocket.walletcore.shared.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class RequestFirewallTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    @DisplayName("S9: a path rejected by the firewall answers Problem Details")
    void rejectedPathAnswersProblemDetails() throws Exception {
        for (var path : new String[] {"/api/v1//wallets", "/api/v1/wallets/%2Fx", "/api/v1/./wallets"}) {
            mockMvc.perform(get(URI.create(path)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
    }
}
