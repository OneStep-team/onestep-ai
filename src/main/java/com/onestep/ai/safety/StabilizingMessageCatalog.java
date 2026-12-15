package com.onestep.ai.safety;

import com.onestep.ai.common.model.AlertCategory;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 위험 발화 유형(AlertCategory)별 초등 아동 친화적 안정화 문구 카탈로그.
 * 평가/비난 표현("틀렸어", "안 돼" 등) 없이 정서적 안정과 신뢰할 수 있는 어른 연결을 안내한다.
 */
@Component
public class StabilizingMessageCatalog {

    private final Map<AlertCategory, String> messages;

    public StabilizingMessageCatalog() {
        EnumMap<AlertCategory, String> map = new EnumMap<>(AlertCategory.class);
        map.put(
                AlertCategory.SELF_HARM,
                "지금 마음이 많이 힘들구나. 잠깐 멈추고 숨을 크게 쉬어 보자. "
                        + "옆에 있는 보호자나 믿을 수 있는 어른에게 지금 마음을 꼭 이야기해 주면 좋겠어."
        );
        map.put(
                AlertCategory.VIOLENCE,
                "많이 화가 나고 속상했구나. 지금은 잠깐 멈추고 마음을 가라앉혀 보자. "
                        + "힘든 마음은 다치지 않게 어른에게 말로 도움을 요청해도 괜찮아."
        );
        map.put(
                AlertCategory.ANXIETY,
                "마음이 불안하고 무서웠구나. 여기는 안전한 곳이야. "
                        + "천천히 숨을 쉬고, 옆에 있는 보호자에게 지금 마음을 이야기해 보자."
        );
        this.messages = Map.copyOf(map);
    }

    public String get(AlertCategory category) {
        if (category == null) {
            return "지금 마음이 힘들다면 잠깐 쉬어 가도 괜찮아. 옆에 있는 보호자에게 이야기해 보자.";
        }
        return messages.get(category);
    }
}
