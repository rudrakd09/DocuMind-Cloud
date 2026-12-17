package com.documind.api;

import com.documind.document.DocumentService;
import com.documind.qa.QuestionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ActiveProfiles("test")
@TestPropertySource(properties = "documind.security.api-key=s3cret-key")
class ApiKeyFilterTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    DocumentService documents;

    @MockitoBean
    QuestionService questions;

    @Test
    void rejectsRequestsWithoutTheKey() throws Exception {
        mvc.perform(get("/api/documents"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.detail").value("This server requires an access key."));

        mvc.perform(get("/api/documents").header("X-API-Key", "wrong"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("The access key is not valid."));
    }

    @Test
    void acceptsTheConfiguredKey() throws Exception {
        given(documents.list()).willReturn(List.of());

        mvc.perform(get("/api/documents").header("X-API-Key", "s3cret-key")).andExpect(status().isOk());
    }

    @Test
    void leavesHealthAndPreflightOpen() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authRequired").value(true));

        mvc.perform(options("/api/documents")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "X-API-Key"))
                .andExpect(status().isOk());
    }
}
