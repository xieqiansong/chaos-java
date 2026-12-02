package lan.chaos.customerservice.model;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * 向量库配置：决定 RAG 用哪种存储实现。
 *
 * <p>WHY：业务代码只依赖 {@link VectorStore} 接口，具体实现交给 profile——
 * 这正是"面向接口编程"在 AI 工程里的收益：换存储不用改一行业务代码。</p>
 *
 * <ul>
 *   <li>默认：内存版 {@link SimpleVectorStore}，零依赖、测试友好，重启即丢。
 *       只有 EmbeddingModel 存在时才生效（由 OpenAI starter 自动提供）；</li>
 *   <li>{@code pgvector} profile：由 Spring AI starter 自动配置 PgVectorStore（持久化到 Postgres），
 *       数据源绑定 application-pgvector.yml 的 spring.datasource.*。</li>
 * </ul>
 */
@Configuration
public class VectorStoreConfig {

    /**
     * 默认内存向量库：仅在 EmbeddingModel 存在 && 未启用 pgvector profile 时生效。
     * 没有 EmbeddingModel（未配置 API Key 或本地 llama-server 无 embedding）时整个 RAG 子系统不激活，
     * 业务降级为纯对话——这是开发环境零外部依赖的关键。
     */
    @Bean
    @Profile("!pgvector")
    public VectorStore simpleVectorStore(EmbeddingModel embeddingModel) {
        return SimpleVectorStore.builder(embeddingModel).build();
    }
}
