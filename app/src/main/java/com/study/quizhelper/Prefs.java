package com.study.quizhelper;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    public String getBase() {
        return sp.getString("base", "https://open.bigmodel.cn/api/paas/v4");
    }

    public void setBase(String v) {
        if (v == null || v.trim().isEmpty()) {
            throw new IllegalArgumentException("Base URL 不能为空");
        }
        String b = v.trim();
        if (!b.startsWith("http://") && !b.startsWith("https://")) {
            throw new IllegalArgumentException("Base URL 必须以 http:// 或 https:// 开头");
        }
        sp.edit().putString("base", b).apply();
    }

    public String getKey() {
        return sp.getString("key", "");
    }

    public void setKey(String v) {
        if (v == null) {
            v = "";
        }
        sp.edit().putString("key", v.trim()).apply();
    }

    public String getModel() {
        return sp.getString("model", "glm-4v-flash");
    }

    public void setModel(String v) {
        if (v == null || v.trim().isEmpty()) {
            throw new IllegalArgumentException("模型名不能为空");
        }
        sp.edit().putString("model", v.trim()).apply();
    }

    public float getThreshold() {
        return sp.getFloat("threshold", 0.50f);
    }

    public void setThreshold(float v) {
        if (v < 0 || v > 1) {
            throw new IllegalArgumentException("阈值必须在 0~1 之间");
        }
        sp.edit().putFloat("threshold", v).apply();
    }

    /** 启动前校验关键配置，返回空字符串表示通过，否则返回稳定错误文案（不对外暴露堆栈） */
    public String validateConfig() {
        String base = getBase();
        if (base == null || base.trim().isEmpty()) {
            return "Base URL 未填写，请在配置页填写后重试";
        }
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            return "Base URL 格式不正确，应以 http:// 或 https:// 开头";
        }
        String key = getKey();
        if (key == null || key.trim().isEmpty()) {
            return "API Key 未填写，请在配置页填写后重试";
        }
        String model = getModel();
        if (model == null || model.trim().isEmpty()) {
            return "模型名未填写，请在配置页填写后重试";
        }
        return "";
    }

    /** 题型锁定：""=自动识别，Matcher.TYPE_CHOICE=单选，Matcher.TYPE_JUDGE=判断 */
    public String getLockType() {
        return sp.getString("lockType", "");
    }

    public void setLockType(String v) {
        sp.edit().putString("lockType", v == null ? "" : v).apply();
    }

    public int getOverlayX() {
        return sp.getInt("ox", 24);
    }

    public int getOverlayY() {
        return sp.getInt("oy", 160);
    }

    public void setOverlayPos(int x, int y) {
        sp.edit().putInt("ox", x).putInt("oy", y).apply();
    }

    /** 答错拉黑记录：一行一条「题干指纹\t题库原题」 */
    public String getWrongPairs() {
        return sp.getString("wrong_pairs", "");
    }

    public void addWrongPair(String key, String bankQ) {
        if (key == null || bankQ == null || key.length() == 0 || bankQ.length() == 0) {
            return;
        }
        String line = key + "\t" + bankQ + "\n";
        String cur = getWrongPairs();
        if (cur.contains(line)) {
            return;
        }
        String next = cur + line;
        // 控制体积：超过 20KB 丢掉前面一半，只保留最近记录
        if (next.length() > 20000) {
            int cut = next.indexOf('\n', next.length() / 2);
            if (cut > 0) {
                next = next.substring(cut + 1);
            }
        }
        sp.edit().putString("wrong_pairs", next).apply();
    }

    public void clearWrongPairs() {
        sp.edit().putString("wrong_pairs", "").apply();
    }

    public void setLastError(String s) {
        sp.edit().putString("lastError", s == null ? "" : s).apply();
    }

    public String getLastError() {
        return sp.getString("lastError", "");
    }

    /** 是否已完成首次引导并启动过自动答题（避免每次都弹向导页） */
    public boolean isAutoStarted() {
        return sp.getBoolean("autoStarted", false);
    }

    public void setAutoStarted(boolean v) {
        sp.edit().putBoolean("autoStarted", v).apply();
    }

    /** 简易模式：为年纪大的同事准备，界面只保留最必要项，自动答题默认开启 */
    public boolean isEasyMode() {
        return sp.getBoolean("easyMode", false);
    }

    public void setEasyMode(boolean v) {
        sp.edit().putBoolean("easyMode", v).apply();
    }

    /** 临时标记：配置界面点「自动答题」后，在 onActivityResult 里传给服务自动开监控 */
    public void putBoolean(String key, boolean v) {
        sp.edit().putBoolean(key, v).apply();
    }

    public boolean getBoolean(String key, boolean def) {
        return sp.getBoolean(key, def);
    }

    public boolean contains(String key) {
        return sp.contains(key);
    }

    public void putString(String key, String v) {
        sp.edit().putString(key, v == null ? "" : v).apply();
    }

    public String getString(String key, String def) {
        return sp.getString(key, def);
    }

    public void putInt(String key, int v) {
        sp.edit().putInt(key, v).apply();
    }

    public int getInt(String key, int def) {
        return sp.getInt(key, def);
    }
}
