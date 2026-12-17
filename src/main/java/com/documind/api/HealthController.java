package com.documind.api;

import com.documind.ai.AnswerGenerator;
import com.documind.ai.EmbeddingProvider;
import com.documind.config.DocuMindProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public liveness and capability check. The frontend reads it to learn whether an
 * access key is required and how large an upload may be. Database health lives at
 * {@code /actuator/health}.
 */
@RestController
public class HealthController {

    public record Health(
            String status,
            String service,
            String version,
            String aiProvider,
            String chatModel,
            String embeddingModel,
            boolean authRequired,
            long maxUploadBytes
    ) {}

    private final Health health;

    public HealthController(DocuMindProperties properties,
                            ObjectProvider<EmbeddingProvider> embeddings,
                            ObjectProvider<AnswerGenerator> generator,
                            ObjectProvider<BuildProperties> build,
                            @Value("${spring.servlet.multipart.max-file-size:1MB}") DataSize maxUpload) {
        BuildProperties buildInfo = build.getIfAvailable();
        EmbeddingProvider embeddingProvider = embeddings.getIfAvailable();
        AnswerGenerator answerGenerator = generator.getIfAvailable();
        this.health = new Health(
                "UP",
                "DocuMind Cloud",
                buildInfo == null ? "dev" : buildInfo.getVersion(),
                properties.ai().provider().name().toLowerCase(),
                answerGenerator == null ? properties.ai().chatModel() : answerGenerator.modelName(),
                embeddingProvider == null ? properties.ai().embeddingModel() : embeddingProvider.modelName(),
                properties.security().enabled(),
                maxUpload.toBytes());
    }

    @GetMapping("/api/health")
    public Health health() {
        return health;
    }
}
