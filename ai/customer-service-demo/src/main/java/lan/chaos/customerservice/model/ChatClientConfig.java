package lan.chaos.customerservice.model;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 模型适配层配置：统一 ChatClient 构造，屏蔽底层模型差异。
 *
 * <p>WHY：客服场景的 ChatClient 有一个默认行为——角色设定（企业知识助手，
 * 只能依据检索资料回答）。RAG 增强暂未纳入（Spring AI 1.1.0 尚未内置 QuestionAnswerAdvisor，
 * 后续接入向量库时参考 {@code springai-demo} 的 {@code RagService} 手动织入）。</p>
 */
@Configuration
public class ChatClientConfig {

    private static final Logger log = LoggerFactory.getLogger(ChatClientConfig.class);

    private static final String SYSTEM_PROMPT = """
            你是企业智能客服助手。回答要直接、专业、面向客户。
            如果资料中没有答案，就诚实告知"抱歉，这个问题我暂时无法解答，请稍后或转人工客服"。
            涉及技术细节时给出清晰的要点列表。回答用中文。
            """;

    @Bean
    public ChatClient customerChatClient(ChatClient.Builder builder) {
        log.info("构造默认 ChatClient（纯对话模式）");
        return builder
                .defaultSystem(SYSTEM_PROMPT)
                .defaultAdvisors(new SimpleLoggerAdvisor())
                .build();
    }
}
