package com.consultai.llm;

import com.consultai.auth.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Administrator LLM provider configuration endpoints protected by {@code ROLE_ADMIN}.
 */
@RestController
@RequestMapping("/api/admin/llm-configs")
public class AdminLlmConfigController {

    private final LlmConfigService llmConfigService;
    private final LlmConnectivityService llmConnectivityService;

    public AdminLlmConfigController(
            LlmConfigService llmConfigService,
            LlmConnectivityService llmConnectivityService
    ) {
        this.llmConfigService = llmConfigService;
        this.llmConnectivityService = llmConnectivityService;
    }

    @GetMapping
    public List<LlmConfigDto> listAll() {
        return llmConfigService.listAll();
    }

    @GetMapping("/{id}")
    public LlmConfigDto getById(@PathVariable UUID id) {
        return llmConfigService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LlmConfigDto create(@RequestBody LlmConfigUpsertRequest request) {
        return llmConfigService.create(request);
    }

    @PutMapping("/{id}")
    public LlmConfigDto update(@PathVariable UUID id, @RequestBody LlmConfigUpsertRequest request) {
        return llmConfigService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public Map<String, String> delete(@PathVariable UUID id) {
        llmConfigService.delete(id);
        return Map.of("message", "模型配置已删除");
    }

    @PostMapping("/{id}/default")
    public LlmConfigDto setDefault(@PathVariable UUID id) {
        return llmConfigService.setDefault(id);
    }

    @PostMapping("/{id}/toggle")
    public LlmConfigDto toggleEnabled(
            @PathVariable UUID id,
            @Valid @RequestBody ToggleLlmConfigRequest request
    ) {
        return llmConfigService.toggleEnabled(id, request.enabled());
    }

    @PostMapping("/{id}/test-vision")
    public ConnectivityTestResult testVision(@PathVariable UUID id, @AuthenticationPrincipal AuthenticatedUser operator) {
        return llmConnectivityService.testVision(id, operator.id());
    }

    @PostMapping("/{id}/test")
    public ConnectivityTestResult testConnectivity(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return llmConnectivityService.testConnectivity(id, operator.id());
    }
}
