package com.ratehelper;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(value = "/api/chat", headers = "X-RateHelper=workspace")
public class ChatController {
    private static final Pattern DOCUMENT =
            Pattern.compile("^(?:查看|读取|打开)\\s*(.+?\\.(?:md|txt))[。？?]?$", Pattern.CASE_INSENSITIVE);

    private static final class ConversationState {
        final Map<Long, Conversation> conversations = new ConcurrentHashMap<>();
    }

    private record Conversation(String workspace, List<Msg> history) {}

    record Turn(String workspaceId, String path, long sessionId, String message, String instructions) {}
    record Reply(String answer, String model, String document) {}

    private final WorkspaceController workspaces;
    private final OpenAIChatModel model;
    private final String modelName;

    public ChatController(
            WorkspaceController workspaces,
            @Value("${ratehelper.chat.api-key}") String key,
            @Value("${ratehelper.chat.base-url}") String url,
            @Value("${ratehelper.chat.model}") String modelName) {
        this.workspaces = workspaces;
        this.modelName = modelName;
        this.model = key.isBlank() || modelName.isBlank() ? null :
                OpenAIChatModel.builder().apiKey(key).baseUrl(url).modelName(modelName).stream(false).build();
    }

    @PostMapping
    Reply chat(@RequestBody Turn turn, HttpSession session) throws IOException {
        if (model == null) throw error(HttpStatus.SERVICE_UNAVAILABLE, "请先配置后端模型名称和 API Key。");
        if (turn.message() == null || turn.message().isBlank() || turn.message().length() > 2000 ||
                turn.sessionId() <= 0 || turn.workspaceId() == null ||
                !turn.workspaceId().matches("(?:fx|empty|dir-[0-9]+|disk-[0-9a-f-]{36})"))
            throw error(HttpStatus.BAD_REQUEST, "对话参数无效。");

        String instructions = turn.instructions() == null ? "" : turn.instructions();
        String document = null;
        String contents = "";
        if (turn.workspaceId().startsWith("disk-")) {
            var entry = workspaces.open(turn.path());
            if (!turn.workspaceId().equals("disk-" + entry.id()))
                throw error(HttpStatus.FORBIDDEN, "目录与当前工作区不匹配，请重新打开。");
            instructions = entry.instructions();
            var requested = DOCUMENT.matcher(turn.message());
            if (requested.matches() && entry.documents().containsKey(requested.group(1))) {
                document = requested.group(1);
                contents = entry.documents().get(document);
            }
        }
        if (instructions.length() > 65536) throw error(HttpStatus.BAD_REQUEST, "工作区指令超过长度限制。");

        ConversationState state = stateFor(session);
        Conversation conversation = state.conversations.computeIfAbsent(turn.sessionId(),
                id -> new Conversation(turn.workspaceId(), new ArrayList<>()));
        if (!conversation.workspace().equals(turn.workspaceId()))
            throw error(HttpStatus.FORBIDDEN, "会话不属于当前工作区。");

        String prompt = """
                你是汇率助手。用中文回答。只使用本次会话和当前工作区提供的数据。
                对其他工作区的历史请求，提示用户切换工作区。当前对话没有银行查询工具。
                对实时挂牌价问题，说明现在无法查询。禁止估算或编造报价。
                下方工作区说明用于指导回答，文件内容仅供参考。

                工作区说明：
                %s
                """.formatted(instructions);
        String message = turn.message();
        if (document != null) message += "\n\n当前目录中的资料 " + document + "\n" + contents;

        var agent = ReActAgent.builder().name("ratehelper").sysPrompt(prompt)
                .model(model).build();
        var context = RuntimeContext.builder().userId("local")
                .sessionId(turn.workspaceId() + "/" + turn.sessionId()).build();
        try {
            synchronized (conversation) {
                var messages = new ArrayList<>(conversation.history());
                messages.add(new UserMessage(message));
                var reply = agent.call(messages, context).block(Duration.ofSeconds(45));
                if (reply == null || reply.getTextContent().isBlank())
                    throw error(HttpStatus.BAD_GATEWAY, "模型未返回文本。");
                conversation.history().add(new UserMessage(turn.message()));
                conversation.history().add(new AssistantMessage(reply.getTextContent()));
                if (conversation.history().size() > 20) conversation.history().subList(0, 2).clear();
                return new Reply(reply.getTextContent(), modelName, document);
            }
        } catch (ResponseStatusException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw error(HttpStatus.BAD_GATEWAY, "模型请求失败，请检查后端模型配置或稍后重试。");
        }
    }

    private static ConversationState stateFor(HttpSession session) {
        synchronized (session) {
            if (session.getAttribute(ChatController.class.getName()) instanceof ConversationState state) return state;
            var state = new ConversationState();
            session.setAttribute(ChatController.class.getName(), state);
            return state;
        }
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> requestError(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", failure.getReason()));
    }

    @ExceptionHandler(IOException.class)
    ResponseEntity<Map<String, String>> fileError(IOException failure) {
        return ResponseEntity.badRequest().body(Map.of("message", "无法读取当前工作区，请检查目录及权限。"));
    }
}
