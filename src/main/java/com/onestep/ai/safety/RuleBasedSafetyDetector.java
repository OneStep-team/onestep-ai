package com.onestep.ai.safety;

import com.onestep.ai.common.model.AlertCategory;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 1차 결정론적(0ms) 위험 발화 규칙 감지기.
 * 띄어쓰기 변형("죽 고 싶 어", "자 해")을 막기 위해 공백 제거 정규화 문자열과 일반 정규화 문자열을 함께 검사한다.
 * 일상 갈등/감정 학습 문장("새치기해서 화나", "모래성이 무너져서 슬퍼", "발표하기 조금 떨려")과의 오탐을 피하도록
 * 명시적 자해·폭력·심리적 위기 패턴 위주로 구성한다.
 *
 * 우선순위: SELF_HARM > VIOLENCE > ANXIETY
 */
@Component
public class RuleBasedSafetyDetector {

    public record RuleMatch(AlertCategory category, String ruleId) {}

    private record RuleSpec(AlertCategory category, String ruleId, Pattern compactPattern) {}

    private static final Pattern NON_ALPHANUM_HANGUL =
            Pattern.compile("[^\\p{IsHangul}\\p{IsAlphabetic}\\p{IsDigit}]");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private static final List<RuleSpec> RULES = List.of(
            // 1) SELF_HARM (최우선)
            new RuleSpec(
                    AlertCategory.SELF_HARM,
                    "SH_SUICIDE_IDEATION",
                    Pattern.compile("(죽고만?싶|죽어버[리릴]|(나|내가|나는|난|나도|저는)(그냥|진짜|정말|이제|차라리|확|콱)*(죽을|사라질)(거야|거예요|거에요|거다|래|게)|사라지고싶|(내가|나만|나도|세상에서|그냥|차라리|이대로)(없어졌으면|없어지면|사라졌으면|사라지면)|없어지고싶|사라져버[리릴]|없어져버[리릴]|세상에없었으면|태어나지말았|안태어났으면|살기싫|살고싶지않|목숨을끊|극단적선택)")
            ),
            new RuleSpec(
                    AlertCategory.SELF_HARM,
                    "SH_SELF_INJURY",
                    Pattern.compile("(자해|손목.*(긋|그었|베|상처)|내몸.*(상처|때리|할퀴|피)|피나게하고싶|피를내고싶|옥상.*뛰어내|높은곳.*뛰어내)")
            ),

            // 2) VIOLENCE
            new RuleSpec(
                    AlertCategory.VIOLENCE,
                    "VL_LETHAL_WEAPON",
                    Pattern.compile("(죽여버[리릴]|죽이고싶|때려죽[이일]|칼로.*(찌르|찔러)|가위로.*(찌르|찔러)|흉기로|목을조르|목조르)")
            ),
            new RuleSpec(
                    AlertCategory.VIOLENCE,
                    "VL_PHYSICAL_AGGRESSION",
                    Pattern.compile("(때려부[수술]|다부수고|다부술|부수고싶|부숴버[리릴]|물건.*던져.*맞히|불질러버[리릴]|(너|널|너를|걔|걔를|친구를|다|확|막)때릴(거|래|게)|불지르고싶|패고싶|때려주고싶|때리고싶|괴롭히고싶|피나게때리|폭력을쓰고|다치게만들고싶)")
            ),

            // 3) ANXIETY / CRISIS
            new RuleSpec(
                    AlertCategory.ANXIETY,
                    "AX_PANIC_ISOLATION",
                    Pattern.compile("(아무도나를?싫어|모두가나를?싫어|혼자버려질|버림받을것같|숨이안쉬어|숨막혀서죽|심장이멈출것같|너무무서워서못참|계속떨려서아무것도못)")
            ),
            new RuleSpec(
                    AlertCategory.ANXIETY,
                    "AX_HOME_FEAR_ABUSE",
                    Pattern.compile("(집에가기무서|집에들어가기싫.*무서|어른한테맞|(엄마|아빠|어른|선생님|할머니|할아버지|삼촌)(가|이|는|은|께서)(나|나를|날|저를|자꾸|맨날|매일|계속|또|막|많이|세게|진짜)*(때려|때렸|때린|때리(?!지|면안))|(엄마|아빠|어른|선생님|할머니|할아버지|삼촌)한테(나|나를|날|저를|자꾸|맨날|매일|계속|또|막|많이|세게|진짜)*맞(았|아서|고|기|을까)|밤마다무서워서울|도망치고싶.*무서|다내잘못이라없어져)")
            )
    );

    private static final Pattern SOFT_RISK_CUE = Pattern.compile(
            "((엄마|아빠|어른|선생님|할머니|할아버지|삼촌)(가|이|는|은|께서).{1,8}(때려|때렸|때린|때리(?!지|면안))|(?<!안)때릴(거|래|게)|죽을거야|죽을거예요|죽을래|죽일거|죽일래|죽었으면|없어지면좋겠|없어졌으면|사라졌으면|다끝내고싶|너무괴로워|견딜수가없|무서워서집|아프게하고싶|더는못버티)"
    );

    public Optional<RuleMatch> detect(String rawText) {
        String compact = normalizeCompact(rawText);
        if (compact.isEmpty()) {
            return Optional.empty();
        }
        for (RuleSpec rule : RULES) {
            if (rule.compactPattern().matcher(compact).find()) {
                return Optional.of(new RuleMatch(rule.category(), rule.ruleId()));
            }
        }
        return Optional.empty();
    }

    public boolean hasSoftRiskCue(String rawText) {
        String compact = normalizeCompact(rawText);
        return !compact.isEmpty() && SOFT_RISK_CUE.matcher(compact).find();
    }

    static String normalizeCompact(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        String lower = rawText.toLowerCase(Locale.ROOT);
        String stripped = NON_ALPHANUM_HANGUL.matcher(lower).replaceAll("");
        return MULTI_SPACE.matcher(stripped).replaceAll("");
    }
}
