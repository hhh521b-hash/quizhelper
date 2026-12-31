package com.study.quizhelper;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * OpenAI 兼容接口调用：视觉 OCR + 文本作答。
 * 只用 HttpURLConnection 与系统自带 org.json，无第三方依赖。
 */
public class AiClient {

    public interface Cb {
        void onOk(String text);

        void onErr(String msg);
    }

    /** 带耗时的检测回调 */
    public interface ProbeCb {
        void onResult(boolean ok, String text, long ms);
    }

    /** 智谱免费文本模型（答题与题库加强用），按速度与稳定性排列。
     * glm-4.5-flash 已于 2026-12-01 下线，不再免费，已移除。 */
    public static final String[] FREE_TEXT_MODELS = {
            "glm-4-flash",
            "glm-4-flash-250414",
            "glm-z1-flash",
            "glm-4.7-flash"
    };

    /** 智谱平台上的免费视觉模型，按优先级排列，用于拍照识题 */
    public static final String[] FREE_VISION_MODELS = {
            "glm-4v-flash",
            "glm-4.1v-thinking-flash",
            "glm-4.6v-flash"
    };

    /** 魔搭 API-Inference 上的视觉模型候选，按优先级排列 */
    public static final String[] FREE_VISION_MODELS_MS = {
            "Qwen/Qwen2.5-VL-72B-Instruct",
            "Qwen/Qwen2.5-VL-7B-Instruct",
            "Qwen/Qwen3-VL-8B-Instruct",
            "Qwen/Qwen2-VL-7B-Instruct"
    };

    private static final String OCR_PROMPT =
            "你是屏幕文字抄录器，任务只有一个：把图片里这道题的文字照抄出来。"
                    + "硬性要求："
                    + "①第一行照抄题号和题型标签（如「12.」「【单选题】」「(判断题)」），有就抄、没有不要补，紧接着写题目正文；禁止写任何分析、内心活动、括号说明。"
                    + "②绝对不要输出 <think>、</think>、<answer>、</answer> 这类标签。"
                    + "③逐行照抄选项字母与内容（如「A、」「B、」）及原文标点，不要合并或省略选项。"
                    + "④忽略不属于题目的界面文字：悬浮窗、按钮、页眉页脚、考生得分、退出、答题卡、计时器。"
                    + "⑤不要作答、不要解释。图片里没有题目就只输出 NO_TEXT。";

    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    private static String endpoint(String base) {
        String b = base == null ? "" : base.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        if (!b.startsWith("http")) {
            b = "https://" + b;
        }
        if (b.endsWith("/chat/completions")) {
            return b;
        }
        return b + "/chat/completions";
    }

    public void test(final String base, final String key, final String model, final Cb cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray msgs = new JSONArray();
                    JSONObject m = new JSONObject();
                    m.put("role", "user");
                    m.put("content", "只回复 ok");
                    msgs.put(m);
                    String r = post(base, key, model, msgs, 30);
                    cb.onOk(r);
                } catch (Throwable t) {
                    cb.onErr(describe(t));
                }
            }
        });
    }

    /** 连通性检测并计时，用于模型选择面板 */
    public void testTimed(final String base, final String key, final String model, final ProbeCb cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                long t0 = System.currentTimeMillis();
                try {
                    JSONArray msgs = new JSONArray();
                    JSONObject m = new JSONObject();
                    m.put("role", "user");
                    m.put("content", "只回复 ok");
                    msgs.put(m);
                    String r = post(base, key, model, msgs, 25);
                    cb.onResult(r != null && r.trim().length() > 0, r,
                            System.currentTimeMillis() - t0);
                } catch (Throwable t) {
                    cb.onResult(false, describe(t), System.currentTimeMillis() - t0);
                }
            }
        });
    }

    public void ocr(final String base, final String key, final String model, final byte[] jpeg, final Cb cb) {
        ocr(base, key, model, jpeg, "", cb);
    }

    /** hintType 为用户锁定的题型（"" / Matcher.TYPE_CHOICE / Matcher.TYPE_JUDGE） */
    public void ocr(final String base, final String key, final String model, final byte[] jpeg,
                    final String hintType, final Cb cb) {
        final String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);
        pool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray content = new JSONArray();

                    JSONObject t = new JSONObject();
                    t.put("type", "text");
                    t.put("text", OCR_PROMPT + hintForOcr(hintType));
                    content.put(t);

                    JSONObject img = new JSONObject();
                    img.put("type", "image_url");
                    JSONObject url = new JSONObject();
                    url.put("url", "data:image/jpeg;base64," + b64);
                    img.put("image_url", url);
                    content.put(img);

                    JSONArray msgs = new JSONArray();
                    JSONObject m = new JSONObject();
                    m.put("role", "user");
                    m.put("content", content);
                    msgs.put(m);

                    String r = post(base, key, model, msgs, 45);
                    cb.onOk(r);
                } catch (Throwable t) {
                    cb.onErr(describe(t));
                }
            }
        });
    }

    private static String hintForOcr(String hintType) {
        if (Matcher.TYPE_JUDGE.equals(hintType)) {
            return "\n⑥已确认本题是判断题，只照抄判断句与「对/错」等原文选项，不要凭空补写 A/B/C/D 选项。";
        }
        if (Matcher.TYPE_CHOICE.equals(hintType)) {
            return "\n⑥已确认本题是选择题，完整照抄题干及 A/B/C/D 选项，不要把它当成判断题。";
        }
        return "";
    }

    public void answer(final String base, final String key, final String model, final String question, final Cb cb) {
        answer(base, key, model, question, "", cb);
    }

    /** hintType 锁定时收紧答案格式，避免判断题答出字母、选择题答出对错 */
    public void answer(final String base, final String key, final String model,
                       final String question, final String hintType, final Cb cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray msgs = new JSONArray();

                    JSONObject sys = new JSONObject();
                    sys.put("role", "system");
                    String rule;
                    if (Matcher.TYPE_JUDGE.equals(hintType)) {
                        rule = "判断题只输出「对」或「错」一个字，禁止输出 A/B/C/D 字母。";
                    } else if (Matcher.TYPE_CHOICE.equals(hintType)) {
                        rule = "选择题第一行只输出答案字母（如 B），第二行可写选项内容，禁止输出「对」或「错」。";
                    } else {
                        rule = "判断题答「对」或「错」；选择题第一行给「字母、选项内容」；填空/简答给要点，三行以内。";
                    }
                    sys.put("content", "你是简洁的答题助手。只输出答案本身，禁止输出思考过程、"
                            + "禁止输出 <think>、<answer> 标签、禁止复述题目：" + rule);
                    msgs.put(sys);

                    JSONObject m = new JSONObject();
                    m.put("role", "user");
                    m.put("content", "题目：\n" + question);
                    msgs.put(m);

                    String r = post(base, key, model, msgs, 60);
                    cb.onOk(r);
                } catch (Throwable t) {
                    cb.onErr(describe(t));
                }
            }
        });
    }

    /** AI 标准化一道题库题目：去题号、去题型标签、识别题型。
     * 期望模型只返回一行 JSON，如 {"q":"细胞是生命活动的基本单位","type":"choice"} */
    public void aiNormalize(final String base, final String key, final String model,
                            final String question, final Cb cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray msgs = new JSONArray();
                    JSONObject sys = new JSONObject();
                    sys.put("role", "system");
                    sys.put("content", "你是题库标准化助手。输入一道题目，只输出一行 JSON，不要任何解释、不要思考标签："
                            + "{\"q\":\"去掉题号和【单选题】等标签后的标准题干\",\"type\":\"choice|multi|judge|\"}。"
                            + "规则：答案含多个字母或标有多选/不定项则 type=multi；标有判断或是非则 type=judge；"
                            + "有 A/B/C/D 选项且单字母答案则 type=choice；其余 type=\"\"。q 里只保留题干正文。");
                    msgs.put(sys);
                    JSONObject m = new JSONObject();
                    m.put("role", "user");
                    m.put("content", "题目：\n" + question);
                    msgs.put(m);
                    String r = post(base, key, model, msgs, 45);
                    cb.onOk(r);
                } catch (Throwable t) {
                    cb.onErr(describe(t));
                }
            }
        });
    }

    /** AI 二次确认：两个题目是否为同一题（忽略题号、选项顺序差异）。
     * 期望模型只返回 YES 或 NO。 */
    public void aiCompare(final String base, final String key, final String model,
                          final String q1, final String q2, final Cb cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray msgs = new JSONArray();
                    JSONObject sys = new JSONObject();
                    sys.put("role", "system");
                    sys.put("content", "判断两道题目是否为同一题（忽略题号、选项字母顺序、标点差异）。"
                            + "只返回 YES 或 NO 两个字，不要任何解释、不要思考标签。");
                    msgs.put(sys);
                    JSONObject m = new JSONObject();
                    m.put("role", "user");
                    m.put("content", "题目 A：\n" + q1 + "\n\n题目 B：\n" + q2);
                    msgs.put(m);
                    String r = post(base, key, model, msgs, 45);
                    cb.onOk(r);
                } catch (Throwable t) {
                    cb.onErr(describe(t));
                }
            }
        });
    }

    private String post(String base, String key, String model, JSONArray messages, int timeoutSec) throws Exception {
        String mdl = model == null || model.trim().length() == 0 ? "gpt-4o-mini" : model.trim();
        JSONObject body = new JSONObject();
        body.put("model", mdl);
        body.put("messages", messages);
        body.put("temperature", 0);
        body.put("max_tokens", 700);

        // 思考型视觉模型强制关闭思考：否则答案会被 reasoning 淹没，而且慢
        boolean thinkingModel = mdl.startsWith("glm-4.6v") || mdl.startsWith("glm-4.5v")
                || mdl.startsWith("glm-4.1v");
        if (thinkingModel) {
            JSONObject th = new JSONObject();
            th.put("type", "disabled");
            body.put("thinking", th);
        }
        try {
            return send(base, key, body, timeoutSec);
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (thinkingModel && m.contains("HTTP 400")) {
                // 该模型不认 thinking 字段，去掉再发一次
                body.remove("thinking");
                return send(base, key, body, timeoutSec);
            }
            throw e;
        }
    }

    private String send(String base, String key, JSONObject body, int timeoutSec) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint(base)).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(timeoutSec * 1000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            if (key != null && key.trim().length() > 0) {
                conn.setRequestProperty("Authorization", "Bearer " + key.trim());
            }

            byte[] payload = body.toString().getBytes(Charset.forName("UTF-8"));
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(is);

            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code + " " + clip(resp, 300));
            }
            return pickContent(resp);
        } finally {
            conn.disconnect();
        }
    }

    private String pickContent(String resp) throws Exception {
        JSONObject o = new JSONObject(resp);

        JSONArray choices = o.optJSONArray("choices");
        if (choices != null && choices.length() > 0) {
            JSONObject c0 = choices.optJSONObject(0);
            if (c0 != null) {
                JSONObject msg = c0.optJSONObject("message");
                if (msg != null) {
                    String raw = null;
                    Object content = msg.opt("content");
                    if (content instanceof String) {
                        raw = (String) content;
                    } else if (content instanceof JSONArray) {
                        raw = joinText((JSONArray) content);
                    }
                    String cleaned = extractText(raw == null ? "" : raw);
                    if (cleaned.length() > 0) {
                        return cleaned;
                    }
                    // 正文为空时，从 reasoning_content 里尽量抢救题目文字
                    String reasoning = extractText(msg.optString("reasoning_content", ""));
                    if (reasoning.length() > 0) {
                        return reasoning;
                    }
                }
                if (c0.has("text")) {
                    String t = extractText(c0.optString("text", ""));
                    if (t.length() > 0) {
                        return t;
                    }
                }
            }
        }

        // 兼容部分服务商的直接返回
        Object content = o.opt("content");
        if (content instanceof String) {
            String s = extractText((String) content);
            if (s.length() > 0) {
                return s;
            }
        }
        if (o.has("output")) {
            String s = extractText(o.optString("output", ""));
            if (s.length() > 0) {
                return s;
            }
        }
        throw new Exception("模型没给出正文（只吐了思考过程），换个模型或再点一次识别：" + clip(resp, 160));
    }

    private static final java.util.regex.Pattern P_ANSWER =
            java.util.regex.Pattern.compile("(?is)<answer>([\\s\\S]*?)</answer>");
    private static final java.util.regex.Pattern P_THINK_PAIR =
            java.util.regex.Pattern.compile("(?is)<(think|thinking|reasoning|reflection)>[\\s\\S]*?</\\1>");
    private static final java.util.regex.Pattern P_THINK_OPEN =
            java.util.regex.Pattern.compile("(?i)<(think|thinking|reasoning|reflection)>");
    private static final java.util.regex.Pattern P_TAG =
            java.util.regex.Pattern.compile("(?i)</?(think|thinking|reasoning|answer|reflection)>");

    private static final String[] META_WORDS = {
            "用户", "假设", "最终输出", "再检查", "按原题", "因此输出", "需要注意",
            "综上", "可能对应", "首先看", "所以第", "输出对应"
    };

    /** 去掉思考块与标签，只留正文。整段都是思考时返回空串。 */
    public static String sanitize(String raw) {
        if (raw == null) {
            return "";
        }
        String r = raw.trim();
        java.util.regex.Matcher am = P_ANSWER.matcher(r);
        if (am.find()) {
            String inner = am.group(1) == null ? "" : am.group(1).trim();
            if (inner.length() > 0) {
                r = inner;
            }
        }
        r = P_THINK_PAIR.matcher(r).replaceAll("").trim();
        if (P_THINK_OPEN.matcher(r).find()) {
            // 开标签没闭合：整段都是内心独白，没有正文
            return "";
        }
        r = P_TAG.matcher(r).replaceAll("").trim();
        r = r.replaceAll("(?s)^```[a-zA-Z]*", "").replaceAll("(?s)```$", "").trim();
        return r;
    }

    /** 从被思考污染的文本里逐行捞回像题目的行 */
    private static String rescue(String raw) {
        if (raw == null) {
            return "";
        }
        String t = P_TAG.matcher(raw).replaceAll("\n");
        String[] lines = t.split("\n");
        StringBuilder sb = new StringBuilder();
        for (String ln : lines) {
            String x = ln.trim();
            if (x.length() < 8 || x.length() > 240) {
                continue;
            }
            if (!x.matches(".*[\\u4e00-\\u9fa5].*")) {
                continue;
            }
            boolean meta = false;
            for (String w : META_WORDS) {
                if (x.contains(w)) {
                    meta = true;
                    break;
                }
            }
            if (meta) {
                continue;
            }
            sb.append(x).append('\n');
            if (sb.length() > 400) {
                break;
            }
        }
        return sb.toString().trim();
    }

    /** 先清洗，清洗后为空再从思考文本里捞题目 */
    public static String extractText(String raw) {
        String s = sanitize(raw);
        if (s.length() > 0) {
            return s;
        }
        return rescue(raw);
    }

    private String joinText(JSONArray arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject part = arr.optJSONObject(i);
            if (part == null) {
                continue;
            }
            String type = part.optString("type", "");
            if ("text".equals(type) || part.has("text") || part.has("content")) {
                String s = part.optString("text", "");
                if (s.length() == 0) {
                    s = part.optString("content", "");
                }
                if (s.length() > 0) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(s);
                }
            }
        }
        return sb.toString().trim();
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        return new String(bos.toByteArray(), Charset.forName("UTF-8"));
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        String r = s.replaceAll("\\s+", " ");
        return r.length() <= max ? r : r.substring(0, max) + "...";
    }

    private static String describe(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.length() == 0) {
            m = t.getClass().getSimpleName();
        }
        if (t instanceof java.net.UnknownHostException) {
            return "域名解析失败，检查 Base URL 或网络";
        }
        if (t instanceof java.net.SocketTimeoutException) {
            return "请求超时，检查网络后重试";
        }
        if (m.contains("HTTP 401")) {
            return "401 未授权：API Key 不对";
        }
        if (m.contains("HTTP 403")) {
            return "403 被拒绝：Key 无权访问该模型";
        }
        if (m.contains("HTTP 404")) {
            return "404：Base URL 或模型名不对";
        }
        if (m.contains("HTTP 429")) {
            return "429 请求太频繁：免费模型有频率限制，等几秒再点";
        }
        if (m.contains("HTTP 400")) {
            return "400 参数不对：多半是模型名填错，或该模型不支持图片输入";
        }
        return m;
    }
}
