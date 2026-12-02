package lan.chaos.customerservice.rag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.TextReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * RAG 检索服务：文档入库（ETL）+ 语义检索。
 *
 * <p>WHY：模型不知道你的私有知识（内部 FAQ、产品文档、运营手册），
 * RAG 让模型"先查资料再回答"——把相关文档片段检索出来塞进提示词，
 * 既降低幻觉，又能让知识随时更新（重建索引即可，不必重训模型）。</p>
 *
 * <p>完整链路：
 * <ol>
 *   <li><b>读取</b>：{@link TextReader} 把资源解析成 {@link Document}；</li>
 *   <li><b>切分</b>：{@link TokenTextSplitter} 按 token 窗口切片（长文档必须切，否则上下文装不下且检索精度差）；</li>
 *   <li><b>向量化入库</b>：{@link VectorStore#add} 内部调用 EmbeddingModel 把文本转成向量；</li>
 *   <li><b>语义检索</b>：{@link VectorStore#similaritySearch} 按向量相似度取回最相关片段；</li>
 *   <li><b>增强生成</b>（由 StreamingChatService 调用）：把片段作为参考资料注入提示词。</li>
 * </ol></p>
 *
 * <p>存储层面向 {@link VectorStore} 抽象编程：具体实现由 {@code VectorStoreConfig} 的 profile 决定——
 * 默认内存版 SimpleVectorStore（零依赖），激活 {@code pgvector} profile 后切换为 PgVectorStore，业务代码一行不动。</p>
 *
 * <p>条件装配：只有 {@link VectorStore} bean 存在时才激活 RAG 子系统——
 * 开发环境未配置 EmbeddingModel 时，本 Bean 不创建，业务降级为纯对话。</p>
 */
@Service
@ConditionalOnBean(VectorStore.class)
public class RagService {

    private static final Logger log = LoggerFactory.getLogger(RagService.class);

    /** 默认检索参数 */
    public static final int DEFAULT_TOP_K = 5;
    public static final double DEFAULT_SIMILARITY_THRESHOLD = 0.6;

    private final VectorStore vectorStore;
    private final TokenTextSplitter splitter;

    public RagService(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
        this.splitter = TokenTextSplitter.builder()
                .withChunkSize(200)
                .withMinChunkSizeChars(50)
                .build();
    }

    // ======================== 检索 ========================

    /**
     * 语义检索：返回与问题最相关的文档片段。
     *
     * @param query 用户问题
     * @param topK 返回数量上限
     * @param similarityThreshold 相似度阈值（0~1，越高越严格）
     */
    public List<Document> search(String query, int topK, double similarityThreshold) {
        log.debug("[RAG] 语义检索: queryHash={}, topK={}, threshold={}",
                cacheKey(query), topK, similarityThreshold);
        try {
            return vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query)
                    .topK(topK)
                    .similarityThreshold(similarityThreshold)
                    .build());
        } catch (Exception e) {
            log.warn("[RAG] 检索异常，返回空列表: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 便捷方法：用默认参数检索。 */
    public List<Document> search(String query) {
        return search(query, DEFAULT_TOP_K, DEFAULT_SIMILARITY_THRESHOLD);
    }

    // ======================== ETL（文档入库） ========================

    /**
     * 文档入库：读取 → 切分 → 向量化 → 写入向量库。
     *
     * @param resource 资源路径（classpath 或文件）
     * @return 切片数量（= 成功入库的 Document 数）
     */
    public int ingest(Resource resource) {
        TextReader reader = new TextReader(resource);
        reader.setCharset(StandardCharsets.UTF_8);
        List<Document> chunks = splitter.apply(reader.get());
        log.info("[RAG] 文档入库: resource={}, chunks={}", resource.getFilename(), chunks.size());
        vectorStore.add(chunks);
        return chunks.size();
    }

    /** 字符串直接入库（适用于动态 FAQ 添加）。 */
    public void ingestString(String content) {
        List<Document> chunks = splitter.apply(List.of(new Document(content)));
        vectorStore.add(chunks);
        log.info("[RAG] 字符串入库: chunks={}", chunks.size());
    }

    // ======================== Prompt 构造 ========================

    /**
     * 把检索到的文档片段拼接到 SystemMessage 中，构造 RAG Prompt。
     *
     * <p>WHY 用 Message 组装而非模板？文档内容可能含 {} 等字符，走模板渲染会被误解析为变量。</p>
     *
     * @param question 用户原始问题
     * @return List.of(SystemMessage(上下文), UserMessage(问题))——由上层 ChatClient 消费
     */
    public List<org.springframework.ai.chat.messages.Message> buildRagMessages(String question) {
        List<Document> docs = search(question);
        if (docs.isEmpty()) {
            log.debug("[RAG] 未检索到资料，降级为纯对话");
            return List.of(
                    new org.springframework.ai.chat.messages.SystemMessage(
                            "你是企业智能客服助手。如果用户问题超出你的知识范围，请诚实告知。"),
                    new org.springframework.ai.chat.messages.UserMessage(question));
        }

        String context = docs.stream()
                .map(Document::getText)
                .collect(Collectors.joining("\n\n---\n\n"));
        log.info("[RAG] 检索到 {} 段文档，总长度 {} chars", docs.size(), context.length());

        return List.of(
                new org.springframework.ai.chat.messages.SystemMessage(
                        """
                        请严格依据下面的【参考资料】回答问题。
                        资料中没有的内容，请直接回答"抱歉，这个问题我暂时无法解答，请稍后或转人工客服"，不要编造。

                        【参考资料】
                        """ + context),
                new org.springframework.ai.chat.messages.UserMessage(question));
    }

    private static String cacheKey(String s) {
        return s.length() > 16 ? s.substring(0, 16) + "..." : s;
    }
}
