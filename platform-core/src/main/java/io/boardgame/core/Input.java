package io.boardgame.core;

import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static io.boardgame.core.Invalid.require;

/** Strictly typed command fields. No coercion of strings, booleans or fractional seat numbers. */
public record Input(Map<String, ?> fields) {
    private static final Pattern INVALID = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}]");

    public static Input of(String type) {
        return new Input(Map.of("type", type));
    }

    public String text(String key) {
        if (fields.get(key) instanceof String s) return s;
        throw new Invalid("缺少或无效的文本字段 " + key);
    }

    public boolean flag(String key) {
        if (fields.get(key) instanceof Boolean b) return b;
        throw new Invalid("缺少或无效的开关字段 " + key);
    }

    public int number(String key) {
        if (fields.get(key) instanceof Integer n) return n;
        throw new Invalid("缺少或无效的整数字段 " + key);
    }

    public Input object(String key) {
        if (!(fields.get(key) instanceof Map<?, ?> raw)) throw new Invalid("配置不完整");
        var result = new java.util.HashMap<String, Object>();
        raw.forEach((name, value) -> result.put(name.toString(), value));
        return new Input(result);
    }

    public List<Integer> team(int count, int size) {
        if (!(fields.get("team") instanceof List<?> raw) || raw.size() != count)
            throw new Invalid("队伍人数不符合要求");
        require(raw.stream().allMatch(s -> s instanceof Integer n && n >= 1 && n <= size)
                && raw.stream().distinct().count() == count, "请按要求选择不同的座位");
        return raw.stream().map(Integer.class::cast).sorted().toList();
    }

    public String label(String key, int max) {
        String s = Normalizer.normalize(text(key), Normalizer.Form.NFKC).strip();
        require(!s.isEmpty() && s.codePointCount(0, s.length()) <= max && !INVALID.matcher(s).find(),
                "请输入 1 到 " + max + " 个有效字符");
        return s;
    }
}
