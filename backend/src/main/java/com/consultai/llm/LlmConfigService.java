package com.consultai.llm;

import com.consultai.common.AppException;
import com.consultai.crypto.SecretCryptoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class LlmConfigService {

    private final LlmConfigRepository repository;
    private final SecretCryptoService cryptoService;

    public LlmConfigService(LlmConfigRepository repository, SecretCryptoService cryptoService) {
        this.repository = repository;
        this.cryptoService = cryptoService;
    }

    public void recordVision(LlmConfigEntity config, String status) {
        if (repository.recordVision(config, status) == 0) throw AppException.conflict("MODEL_CHANGED", "模型配置已变更，请重新测试");
    }

    public List<LlmConfigDto> listAll() {
        return repository.findAll().stream()
                .map(this::toDto)
                .toList();
    }

    public LlmConfigDto getById(UUID id) {
        return toDto(requireEntity(id));
    }

    @Transactional
    public LlmConfigDto create(LlmConfigUpsertRequest request) {
        LlmProtocol protocol = validateRequest(request, true);
        boolean enabled = request.enabled() == null || request.enabled();
        boolean isDefault = Boolean.TRUE.equals(request.isDefault());

        if (isDefault && !enabled) {
            throw AppException.badRequest("CANNOT_DEFAULT_DISABLED", "禁用状态的配置不能设为默认");
        }
        if (isDefault) {
            repository.clearDefault();
        }

        LlmConfigEntity entity = new LlmConfigEntity(
                UUID.randomUUID(),
                request.name().trim(),
                protocol.value(),
                normalizeOptionalUrl(request.baseUrl()),
                cryptoService.encrypt(request.apiKey().trim()),
                request.modelName().trim(),
                request.temperature(),
                request.maxTokens(),
                isDefault,
                enabled,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        repository.insert(entity);
        return toDto(entity);
    }

    @Transactional
    public LlmConfigDto update(UUID id, LlmConfigUpsertRequest request) {
        LlmConfigEntity existing = requireEntity(id);
        LlmProtocol protocol = validateRequest(request, false);

        boolean enabled = request.enabled() != null ? request.enabled() : existing.enabled();
        boolean isDefault = request.isDefault() != null ? request.isDefault() : existing.isDefault();

        if (existing.isDefault() && !isDefault) {
            throw AppException.badRequest("CANNOT_UNSET_DEFAULT", "请通过其他配置设为默认来更换当前默认配置");
        }
        if (isDefault && !enabled) {
            throw AppException.badRequest("CANNOT_DISABLE_DEFAULT", "不能禁用当前默认配置，请先切换默认配置");
        }
        if (isDefault && !existing.isDefault()) {
            repository.clearDefault();
        }

        byte[] apiKeyEnc = (request.apiKey() != null && !request.apiKey().isBlank())
                ? cryptoService.encrypt(request.apiKey().trim())
                : existing.apiKeyEnc();

        LlmConfigEntity updated = new LlmConfigEntity(
                existing.id(),
                request.name().trim(),
                protocol.value(),
                normalizeOptionalUrl(request.baseUrl()),
                apiKeyEnc,
                request.modelName().trim(),
                request.temperature(),
                request.maxTokens(),
                isDefault,
                enabled,
                existing.createdAt()
        );
        return toDto(updated, repository.update(updated));
    }

    @Transactional
    public LlmConfigDto setDefault(UUID id) {
        LlmConfigEntity entity = requireEntity(id);
        if (!entity.enabled()) {
            throw AppException.badRequest("CONFIG_DISABLED", "禁用状态的配置不能设为默认");
        }
        repository.clearDefault();
        repository.setDefault(id);
        return toDto(requireEntity(id));
    }

    public LlmConfigDto toggleEnabled(UUID id, boolean enabled) {
        LlmConfigEntity entity = requireEntity(id);
        if (!enabled && entity.isDefault()) {
            throw AppException.badRequest("CANNOT_DISABLE_DEFAULT", "不能禁用当前默认配置，请先切换默认配置");
        }
        repository.updateEnabled(id, enabled);
        return toDto(requireEntity(id));
    }

    public void delete(UUID id) {
        LlmConfigEntity entity = requireEntity(id);
        if (entity.isDefault()) {
            throw AppException.badRequest("CANNOT_DELETE_DEFAULT", "不能删除当前默认配置，请先更换默认配置");
        }
        if (repository.countBoundProjects(id) > 0) {
            throw AppException.badRequest("CONFIG_IN_USE", "该配置仍被工程绑定，请先解绑后再删除");
        }
        repository.deleteById(id);
    }

    public LlmConfigEntity resolveActiveConfigForProject(UUID boundConfigId) {
        if (boundConfigId != null) {
            LlmConfigEntity bound = repository.findById(boundConfigId)
                    .orElseThrow(() -> AppException.badRequest("PROJECT_MODEL_NOT_FOUND", "工程绑定的模型配置不存在"));
            if (!bound.enabled()) {
                throw AppException.badRequest("PROJECT_MODEL_DISABLED", "工程绑定的模型配置已禁用");
            }
            return bound;
        }
        return repository.findDefaultEnabled()
                .orElseThrow(() -> AppException.badRequest("NO_AVAILABLE_MODEL", "未配置可用模型"));
    }

    public LlmConfigEntity requireEntity(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> AppException.notFound("LLM_CONFIG_NOT_FOUND", "模型配置不存在"));
    }

    private LlmProtocol validateRequest(LlmConfigUpsertRequest req, boolean creating) {
        Map<String, String> fields = new LinkedHashMap<>();

        if (req.name() == null || req.name().isBlank()) {
            fields.put("name", "配置名称不能为空");
        } else if (req.name().trim().length() > 128) {
            fields.put("name", "配置名称不能超过 128 个字符");
        }

        LlmProtocol protocol = LlmProtocol.fromValue(req.protocol()).orElse(null);
        if (protocol == null) {
            fields.put("protocol", "协议仅支持 openai、anthropic 或 gemini");
        }

        if (req.modelName() == null || req.modelName().isBlank()) {
            fields.put("modelName", "模型名不能为空");
        } else if (req.modelName().trim().length() > 128) {
            fields.put("modelName", "模型名不能超过 128 个字符");
        }

        if (creating && (req.apiKey() == null || req.apiKey().isBlank())) {
            fields.put("apiKey", "API Key 不能为空");
        }

        String baseUrl = normalizeOptionalUrl(req.baseUrl());
        if (protocol == LlmProtocol.OPENAI && baseUrl == null) {
            fields.put("baseUrl", "OpenAI 兼容协议必须填写 Base URL");
        } else if (baseUrl != null && !isHttpUrl(baseUrl)) {
            fields.put("baseUrl", "Base URL 必须以 http:// 或 https:// 开头");
        }

        if (req.temperature() != null && (req.temperature() < 0.0 || req.temperature() > 2.0)) {
            fields.put("temperature", "temperature 需在 0.0 到 2.0 之间");
        }

        if (req.maxTokens() != null && req.maxTokens() < 1) {
            fields.put("maxTokens", "maxTokens 必须大于 0");
        }

        if (!fields.isEmpty()) {
            throw AppException.validation("模型配置参数校验失败", fields);
        }
        return protocol;
    }

    private String normalizeOptionalUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private boolean isHttpUrl(String url) {
        String lower = url.toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private LlmConfigDto toDto(LlmConfigEntity entity) {
        return toDto(entity, entity.visionStatus());
    }

    private LlmConfigDto toDto(LlmConfigEntity entity, String visionStatus) {
        String plain = cryptoService.decrypt(entity.apiKeyEnc());
        return new LlmConfigDto(
                entity.id(),
                entity.name(),
                entity.protocol(),
                entity.baseUrl(),
                cryptoService.mask(plain),
                entity.modelName(),
                entity.temperature(),
                entity.maxTokens(),
                entity.isDefault(),
                entity.enabled(),
                entity.createdAt(), visionStatus
        );
    }
}
