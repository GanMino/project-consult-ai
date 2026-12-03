package com.consultai.llm;

import com.consultai.common.AppException;
import com.consultai.crypto.SecretCryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LlmConfigServiceTest {

    private static final String TEST_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Mock
    private LlmConfigRepository repository;

    private SecretCryptoService cryptoService;
    private LlmConfigService service;

    @BeforeEach
    void setUp() {
        cryptoService = new SecretCryptoService(TEST_KEY);
        service = new LlmConfigService(repository, cryptoService);
    }

    @Test
    void openAiWithoutBaseUrlReturnsFieldValidationError() {
        LlmConfigUpsertRequest req = new LlmConfigUpsertRequest(
                "OpenAI Prod",
                "openai",
                "   ",
                "sk-1234567890abcd",
                "gpt-4o",
                0.2,
                2048,
                true,
                false
        );

        assertThatThrownBy(() -> service.create(req))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(appEx.getCode()).isEqualTo("VALIDATION_ERROR");
                    assertThat(appEx.getFields()).containsKey("baseUrl");
                });
    }

    @Test
    void anthropicAndGeminiAllowBlankBaseUrlAndMaskReturnedKey() {
        LlmConfigUpsertRequest anthropicReq = new LlmConfigUpsertRequest(
                "Claude",
                "anthropic",
                "",
                "sk-ant-1234567890wxyz",
                "claude-sonnet-4",
                0.1,
                4096,
                true,
                false
        );

        LlmConfigDto dto = service.create(anthropicReq);
        ArgumentCaptor<LlmConfigEntity> captor = ArgumentCaptor.forClass(LlmConfigEntity.class);
        verify(repository).insert(captor.capture());

        LlmConfigEntity saved = captor.getValue();
        assertThat(saved.baseUrl()).isNull();
        assertThat(cryptoService.decrypt(saved.apiKeyEnc())).isEqualTo("sk-ant-1234567890wxyz");
        assertThat(dto.apiKeyMasked()).isEqualTo("sk-****wxyz");
        assertThat(dto.apiKeyMasked()).doesNotContain("1234567890");

        LlmConfigUpsertRequest geminiReq = new LlmConfigUpsertRequest(
                "Gemini",
                "gemini",
                null,
                "AIzaSyTestKey9876",
                "gemini-2.5-flash",
                null,
                null,
                true,
                false
        );
        LlmConfigDto geminiDto = service.create(geminiReq);
        assertThat(geminiDto.protocol()).isEqualTo("gemini");
        assertThat(geminiDto.baseUrl()).isNull();
        assertThat(geminiDto.apiKeyMasked()).isEqualTo("AIz****9876");
    }

    @Test
    void updatePreservesEncryptedKeyWhenApiKeyBlankAndReEncryptsWhenProvided() {
        UUID id = UUID.randomUUID();
        byte[] originalEnc = cryptoService.encrypt("sk-original-1234");
        LlmConfigEntity existing = new LlmConfigEntity(
                id,
                "OpenAI",
                "openai",
                "https://api.openai.com/v1",
                originalEnc,
                "gpt-4o-mini",
                0.3,
                1024,
                false,
                true,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(repository.findById(id)).thenReturn(Optional.of(existing));

        LlmConfigDto updatedKeep = service.update(id, new LlmConfigUpsertRequest(
                "OpenAI Renamed",
                "openai",
                "https://api.openai.com/v1",
                "   ",
                "gpt-4o",
                0.5,
                2048,
                true,
                false
        ));
        ArgumentCaptor<LlmConfigEntity> captor = ArgumentCaptor.forClass(LlmConfigEntity.class);
        verify(repository).update(captor.capture());
        assertThat(captor.getValue().apiKeyEnc()).isEqualTo(originalEnc);
        assertThat(updatedKeep.apiKeyMasked()).isEqualTo("sk-****1234");

        LlmConfigDto updatedNewKey = service.update(id, new LlmConfigUpsertRequest(
                "OpenAI New Key",
                "openai",
                "https://api.openai.com/v1",
                "sk-rotated-9876",
                "gpt-4o",
                0.5,
                2048,
                true,
                false
        ));
        assertThat(updatedNewKey.apiKeyMasked()).isEqualTo("sk-****9876");
    }

    @Test
    void setDefaultClearsOldDefaultAndRejectsDisabledConfig() {
        UUID enabledId = UUID.randomUUID();
        LlmConfigEntity enabledCfg = sampleEntity(enabledId, false, true);
        LlmConfigEntity nowDefaultCfg = sampleEntity(enabledId, true, true);
        when(repository.findById(enabledId))
                .thenReturn(Optional.of(enabledCfg))
                .thenReturn(Optional.of(nowDefaultCfg));

        LlmConfigDto result = service.setDefault(enabledId);

        assertThat(result.isDefault()).isTrue();
        verify(repository).clearDefault();
        verify(repository).setDefault(enabledId);

        UUID disabledId = UUID.randomUUID();
        when(repository.findById(disabledId)).thenReturn(Optional.of(sampleEntity(disabledId, false, false)));
        assertThatThrownBy(() -> service.setDefault(disabledId))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("CONFIG_DISABLED");
    }

    @Test
    void preventsDisablingOrDeletingDefaultAndBoundConfigs() {
        UUID defaultId = UUID.randomUUID();
        when(repository.findById(defaultId)).thenReturn(Optional.of(sampleEntity(defaultId, true, true)));

        assertThatThrownBy(() -> service.toggleEnabled(defaultId, false))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("CANNOT_DISABLE_DEFAULT");

        assertThatThrownBy(() -> service.delete(defaultId))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("CANNOT_DELETE_DEFAULT");

        UUID boundId = UUID.randomUUID();
        when(repository.findById(boundId)).thenReturn(Optional.of(sampleEntity(boundId, false, true)));
        when(repository.countBoundProjects(boundId)).thenReturn(2L);

        assertThatThrownBy(() -> service.delete(boundId))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("CONFIG_IN_USE");

        UUID freeId = UUID.randomUUID();
        when(repository.findById(freeId)).thenReturn(Optional.of(sampleEntity(freeId, false, true)));
        when(repository.countBoundProjects(freeId)).thenReturn(0L);
        service.delete(freeId);
        verify(repository).deleteById(freeId);
    }

    @Test
    void resolveActiveConfigForProjectEnforcesBindingWithoutSilentFallback() {
        UUID boundEnabledId = UUID.randomUUID();
        LlmConfigEntity boundEnabled = sampleEntity(boundEnabledId, false, true);
        when(repository.findById(boundEnabledId)).thenReturn(Optional.of(boundEnabled));
        assertThat(service.resolveActiveConfigForProject(boundEnabledId)).isEqualTo(boundEnabled);

        UUID boundDisabledId = UUID.randomUUID();
        when(repository.findById(boundDisabledId)).thenReturn(Optional.of(sampleEntity(boundDisabledId, false, false)));
        assertThatThrownBy(() -> service.resolveActiveConfigForProject(boundDisabledId))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("PROJECT_MODEL_DISABLED");

        LlmConfigEntity defaultCfg = sampleEntity(UUID.randomUUID(), true, true);
        when(repository.findDefaultEnabled()).thenReturn(Optional.of(defaultCfg));
        assertThat(service.resolveActiveConfigForProject(null)).isEqualTo(defaultCfg);

        when(repository.findDefaultEnabled()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resolveActiveConfigForProject(null))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("NO_AVAILABLE_MODEL");
    }

    private LlmConfigEntity sampleEntity(UUID id, boolean isDefault, boolean enabled) {
        return new LlmConfigEntity(
                id,
                "Cfg",
                "openai",
                "https://api.openai.com/v1",
                cryptoService.encrypt("sk-test-12345678"),
                "gpt-4o",
                0.2,
                1024,
                isDefault,
                enabled,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
    }
}
