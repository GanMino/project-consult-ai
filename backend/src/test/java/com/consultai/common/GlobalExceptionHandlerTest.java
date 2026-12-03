package com.consultai.common;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new DummyController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void returnsStructuredErrorForAppException() throws Exception {
        mockMvc.perform(get("/test/app-error"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT_ERR"))
                .andExpect(jsonPath("$.message").value("会话正在处理中"))
                .andExpect(jsonPath("$.fields").doesNotExist());
    }

    @Test
    void returnsFieldErrorsForValidationFailure() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fields.name").value("名称不能为空"));
    }

    @Test
    void hidesInternalDetailsOnUnexpectedException() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("服务器内部错误"));
    }

    @Test
    void returnsClean404ForMissingStaticResource() throws Exception {
        mockMvc.perform(get("/test/missing-static"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @RestController
    static class DummyController {
        @GetMapping("/test/app-error")
        void appError() {
            throw AppException.conflict("CONFLICT_ERR", "会话正在处理中");
        }

        @PostMapping("/test/validate")
        void validate(@Valid @RequestBody SampleReq req) {
        }

        @GetMapping("/test/unexpected")
        void unexpected() {
            throw new IllegalStateException("secret=sk-live-123456");
        }

        @GetMapping("/test/missing-static")
        void missingStatic() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.GET, "favicon.ico");
        }
    }

    record SampleReq(@NotBlank(message = "名称不能为空") String name) {
    }
}
