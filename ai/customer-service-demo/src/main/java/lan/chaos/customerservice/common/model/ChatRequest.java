package lan.chaos.customerservice.common.model;

/**
 * 流式对话请求 DTO。
 *
 * <p>WHY：Controller 层入参要有固定结构，但为了单测方便（不用 JSON 序列化），
 * 字段直接 public + setter，构造时也能用 sampleChatRequest() 工厂。</p>
 */
public class ChatRequest {

    /** 用户 ID：用于熔断降级时查找该用户历史对话缓存 */
    private String userId;
    /** 用户提问内容 */
    private String question;

    public ChatRequest() {}

    public ChatRequest(String userId, String question) {
        this.userId = userId;
        this.question = question;
    }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }

    /** 样例数据工厂：单测和控制台 Runner 都能直接用，不用手写入参。 */
    public static ChatRequest sampleChatRequest() {
        return new ChatRequest("user-001", "请介绍一下 Spring WebFlux 和传统 MVC 的核心差异");
    }
}
