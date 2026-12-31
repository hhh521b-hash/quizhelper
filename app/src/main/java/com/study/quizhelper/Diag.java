package com.study.quizhelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;
import java.util.Locale;

/**
 * 诊断日志：逐行 TSV（时间 \t 事件 \t 明细），追加写文件，内存保留最近若干行。
 * 写入失败不影响主流程；文件过大时自动裁剪保留后半段。
 */
public final class Diag {

    private static final Object LOCK = new Object();
    private static final int RING_MAX = 80;
    private static final long MAX_BYTES = 512 * 1024L;
    private static final LinkedList<String> RING = new LinkedList<String>();
    private static File file;
    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    private Diag() {
    }

    public static void init(File dir) {
        synchronized (LOCK) {
            if (dir == null) {
                return;
            }
            file = new File(dir, "diag.txt");
        }
    }

    public static File file() {
        synchronized (LOCK) {
            return file;
        }
    }

    public static void log(String event, String detail) {
        String e = oneLine(event);
        String d = oneLine(detail);
        String line;
        synchronized (LOCK) {
            line = FMT.format(new Date()) + "\t" + e + "\t" + d;
            RING.addLast(line);
            while (RING.size() > RING_MAX) {
                RING.removeFirst();
            }
            if (file == null) {
                return;
            }
            FileWriter w = null;
            try {
                w = new FileWriter(file, true);
                w.write(line);
                w.write('\n');
            } catch (Throwable ignored) {
                // 诊断日志失败不能影响识别主流程，静默降级为仅内存保留
            } finally {
                if (w != null) {
                    try {
                        w.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            trimIfBig();
        }
    }

    /** 返回最近 n 行，供界面/调试用 */
    public static String tail(int n) {
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, RING.size() - Math.max(0, n));
            for (int i = start; i < RING.size(); i++) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(RING.get(i));
            }
            return sb.toString();
        }
    }

    /** 清空日志（调参前使用，避免旧数据干扰离线回放） */
    public static void clear() {
        synchronized (LOCK) {
            RING.clear();
            if (file != null && file.exists()) {
                try {
                    FileWriter w = new FileWriter(file, false);
                    w.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void trimIfBig() {
        if (file == null || file.length() <= MAX_BYTES) {
            return;
        }
        try {
            LinkedList<String> keep = new LinkedList<String>();
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            try {
                String s;
                while ((s = r.readLine()) != null) {
                    keep.addLast(s);
                    while (keep.size() > 1500) {
                        keep.removeFirst();
                    }
                }
            } finally {
                r.close();
            }
            FileWriter w = new FileWriter(file, false);
            try {
                for (String s : keep) {
                    w.write(s);
                    w.write('\n');
                }
            } finally {
                w.close();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String oneLine(String s) {
        if (s == null) {
            return "";
        }
        return s.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }
}
