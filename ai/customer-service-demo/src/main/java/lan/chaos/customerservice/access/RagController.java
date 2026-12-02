package lan.chaos.customerservice.access;

import lan.chaos.customerservice.rag.RagService;
import org.springframework.ai.document.Document;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * RAG 知识库管理端点：文档入库 + 语义检索。
 *
 * <p>WHY 单独做一个 Controller 而不是塞进 StreamingChatController？
 * RAG 管理是运维/运营能力（上传 FAQ、重建索引），和用户 SSE 流式对话完全不同的调用方——
 * 分 Controller 能清晰地区分权限、限流规则和触发场景。</p>
 *
 * <p>条件装配：只有 {@link RagService} Bean 存在时才激活。</p>
 */
@RestController
@RequestMapping("/api/v1/rag")
@ConditionalOnBean(RagService.class)
public class RagController {

    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    /**
     * 文档入库：支持 classpath: 或 file: 前缀路径。
     * 批量模式下用 glob（如 {@code classpath:rag/*.txt}）。
     */
    @PostMapping("/ingest")
    public ResponseEntity<Map<String, Object>> ingest(@RequestBody Map<String, String> body) {
        String path = body.get("path");
        if (path == null || path.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "path required"));
        }

        Map<String, Object> result = new HashMap<>();
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources(path);
            int totalChunks = 0;
            for (Resource r : resources) {
                totalChunks += ragService.ingest(r);
            }
            result.put("files", resources.length);
            result.put("chunks", totalChunks);
        } catch (Exception e) {
            result.put("error", e.getMessage());
        }
        return ResponseEntity.ok(result);
    }

    /** 单条 FAQ 快速入库：用于运营侧动态添加常见问题。 */
    @PostMapping("/faq")
    public ResponseEntity<Map<String, Object>> ingestFaq(@RequestBody Map<String, String> body) {
        String content = body.get("content");
        if (content == null || content.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "content required"));
        }
        ragService.ingestString(content);
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    /** 语义检索：返回与问题最相关的文档片段（调试用，生产一般不暴露）。 */
    @GetMapping("/search")
    public ResponseEntity<Map<String, Object>> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "5") int topK) {
        List<Document> docs = ragService.search(q, topK, RagService.DEFAULT_SIMILARITY_THRESHOLD);
        Map<String, Object> result = new HashMap<>();
        result.put("count", docs.size());
        result.put("results", docs.stream().map(Document::getText).toList());
        return ResponseEntity.ok(result);
    }
}
