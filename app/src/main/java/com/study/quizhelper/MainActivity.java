package com.study.quizhelper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONObject;

/** 配置界面：题库导入、AI 参数、悬浮窗授权与启停 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 11;
    private static final int REQ_PROJ = 12;
    private static final int REQ_NOTIF = 13;
    private static final int REQ_PHOTO = 14;
    private static final int REQ_PICK_IMG = 15;

    private final AiClient ai = new AiClient();
    private Prefs prefs;
    private TextView tvBank;
    private TextView tvLog;
    private TextView tvPerm;
    private TextView tvPhotoQ;
    private TextView tvPhotoA;
    private TextView tvPhotoNote;
    private LinearLayout photoBox;
    private EditText etBase;
    private EditText etKey;
    private EditText etModel;
    private EditText etThreshold;
    private Button btnToggle;
    private TextView tvAutoStatus;
    private Button btnTypeAuto;
    private Button btnTypeChoice;
    private Button btnTypeJudge;
    private Button btnAiEnhance;
    private File photoFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = new Prefs(this);

        tvBank = (TextView) findViewById(R.id.tvBank);
        tvLog = (TextView) findViewById(R.id.tvLog);
        tvPerm = (TextView) findViewById(R.id.tvPerm);
        tvPhotoQ = (TextView) findViewById(R.id.tvPhotoQ);
        tvPhotoA = (TextView) findViewById(R.id.tvPhotoA);
        tvPhotoNote = (TextView) findViewById(R.id.tvPhotoNote);
        photoBox = (LinearLayout) findViewById(R.id.photoBox);
        etBase = (EditText) findViewById(R.id.etBase);        etKey = (EditText) findViewById(R.id.etKey);
        etModel = (EditText) findViewById(R.id.etModel);
        etThreshold = (EditText) findViewById(R.id.etThreshold);
        btnToggle = (Button) findViewById(R.id.btnToggle);
        tvAutoStatus = (TextView) findViewById(R.id.tvAutoStatus);
        btnTypeAuto = (Button) findViewById(R.id.btnTypeAuto);
        btnTypeChoice = (Button) findViewById(R.id.btnTypeChoice);
        btnTypeJudge = (Button) findViewById(R.id.btnTypeJudge);
        btnAiEnhance = (Button) findViewById(R.id.btnAiEnhance);

        loadConfig();
        bindButtons();
        refreshBank();
        refreshPerm();
        requestNotificationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPerm();
        refreshToggle();
        refreshAutoStatus();
        updateTypeButtons();
        String err = prefs.getLastError();
        if (err != null && err.length() > 0) {
            log("上次出错：" + err);
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            }
        }
    }

    private void loadConfig() {
        etBase.setText(prefs.getBase());
        etKey.setText(prefs.getKey());
        etModel.setText(prefs.getModel());
        etThreshold.setText(String.valueOf(prefs.getThreshold()));
        updateTypeButtons();
    }

    private void onTypePicked(String type) {
        prefs.setLockType(type);
        updateTypeButtons();
        toast(type.isEmpty() ? "题型：自动识别（题库题型列 + 题干标签）"
                : (Matcher.TYPE_CHOICE.equals(type) ? "已锁定单选/选择题" : "已锁定判断题"));
    }

    private void updateTypeButtons() {
        String t = prefs.getLockType();
        btnTypeAuto.setText(t.isEmpty() ? "✓ 自动" : "自动");
        btnTypeChoice.setText(Matcher.TYPE_CHOICE.equals(t) ? "✓ 单选" : "单选");
        btnTypeJudge.setText(Matcher.TYPE_JUDGE.equals(t) ? "✓ 判断" : "判断");
        btnTypeAuto.setBackgroundColor(t.isEmpty() ? 0xFFC8E0FF : 0xFFEEEEEE);
        btnTypeChoice.setBackgroundColor(Matcher.TYPE_CHOICE.equals(t) ? 0xFFC8E0FF : 0xFFEEEEEE);
        btnTypeJudge.setBackgroundColor(Matcher.TYPE_JUDGE.equals(t) ? 0xFFC8E0FF : 0xFFEEEEEE);
    }

    private void bindButtons() {
        bindAutoButtons();

        findViewById(R.id.btnPresetZhipu).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etBase.setText("https://open.bigmodel.cn/api/paas/v4");
                etModel.setText("glm-4v-flash");
                save();
                log("已填入智谱免费视觉模型，再填 API Key 后点「测试连通」");
            }
        });

        findViewById(R.id.btnPresetMs).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etBase.setText("https://api-inference.modelscope.cn/v1");
                etModel.setText("Qwen/Qwen2.5-VL-72B-Instruct");
                save();
                log("已填入魔搭免费视觉模型，再填 SDK Token 后点「测试连通」");
            }
        });

        findViewById(R.id.btnImport).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(i, REQ_PICK);
                } catch (Throwable t) {
                    log("打不开文件选择器：" + t.getMessage());
                }
            }
        });

        findViewById(R.id.btnClear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("清空题库")
                        .setMessage("已导入的题目会全部删除，确定吗？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                new Thread(new Runnable() {
                                    @Override
                                    public void run() {
                                        QuestionBank.get(MainActivity.this).clearAll();
                                        runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                log("题库已清空");
                                                refreshBank();
                                            }
                                        });
                                    }
                                }).start();
                            }
                        })
                        .show();
            }
        });

        findViewById(R.id.btnSave).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setBase(etBase.getText().toString().trim());
                prefs.setKey(etKey.getText().toString().trim());
                String model = etModel.getText().toString().trim();
                prefs.setModel(model.length() == 0 ? "gpt-4o-mini" : model);
                float th = 0.55f;
                try {
                    th = Float.parseFloat(etThreshold.getText().toString().trim());
                } catch (Throwable ignored) {
                }
                if (th < 0.2f) {
                    th = 0.2f;
                }
                if (th > 0.95f) {
                    th = 0.95f;
                }
                prefs.setThreshold(th);
                etThreshold.setText(String.valueOf(th));
                log("配置已保存");
            }
        });

        findViewById(R.id.btnTest).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                if (prefs.getKey().length() == 0) {
                    log("先填 API Key 再测试");
                    return;
                }
                testWithFallback();
            }
        });

        findViewById(R.id.btnModelCheck).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                if (prefs.getKey().length() == 0) {
                    toast("先填 API Key 再检测模型");
                    return;
                }
                showModelCheckDialog();
            }
        });

        findViewById(R.id.btnDiag).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportDiag();
            }
        });

        btnAiEnhance.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                if (prefs.getKey().length() == 0) {
                    toast("先填 API Key 再加强题库");
                    return;
                }
                if (QuestionBank.get(MainActivity.this).count() == 0) {
                    toast("题库为空，先导入题库");
                    return;
                }
                aiEnhanceBank();
            }
        });

        btnTypeAuto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onTypePicked("");
            }
        });
        btnTypeChoice.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onTypePicked(Matcher.TYPE_CHOICE);
            }
        });
        btnTypeJudge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onTypePicked(Matcher.TYPE_JUDGE);
            }
        });

        findViewById(R.id.btnPerm).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Settings.canDrawOverlays(MainActivity.this)) {
                    log("悬浮窗权限已授予");
                    return;
                }
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                try {
                    startActivity(i);
                } catch (Throwable t) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                    } catch (Throwable t2) {
                        log("打不开悬浮窗设置：" + t2.getMessage());
                    }
                }
            }
        });

        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {                if (OverlayService.running) {
                    Intent s = new Intent(MainActivity.this, OverlayService.class);
                    boolean stopped = false;
                    try {
                        stopped = stopService(s);
                    } catch (Throwable ignored) {
                    }
                    if (!stopped) {
                        s.setAction(OverlayService.ACTION_STOP);
                        try {
                            startService(s);
                        } catch (Throwable ignored) {
                        }
                    }
                    log("已停止速查：屏幕共享已断开");
                    return;
                }
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("需要悬浮窗权限")
                            .setMessage("启动速查需要「悬浮窗/显示在其他应用上层」权限，才能把答案弹在题目上面。\n\n点「去设置」后，在系统页面里找到「题库助手」并打开「允许显示在其他应用上层」。")
                            .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int which) {
                                    Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:" + getPackageName()));
                                    try {
                                        startActivity(i);
                                    } catch (Throwable t) {
                                        try {
                                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                                        } catch (Throwable t2) {
                                            log("打不开悬浮窗设置：" + t2.getMessage());
                                        }
                                    }
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                    return;
                }
                try {
                    android.media.projection.MediaProjectionManager mpm =
                            (android.media.projection.MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                    startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ);
                } catch (Throwable t) {
                    log("发起截屏授权失败：" + t.getMessage());
                }
            }
        });

        findViewById(R.id.btnPhoto).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startCamera();
            }
        });

        // 相册选图：相机被 ROM 拦住时，用系统相机拍完再到这里选
        findViewById(R.id.btnPick).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (prefs.getKey() == null || prefs.getKey().length() == 0) {
                    log("识别图片要走 AI 视觉接口，先在「2. AI 接口」填 Key 并保存");
                    return;
                }
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                try {
                    startActivityForResult(i, REQ_PICK_IMG);
                } catch (Throwable t) {
                    log("打不开相册：" + t.getMessage());
                }
            }
        });
    }

    /** 打开系统相机，拍完把图存进 cache/capture，回来再识别 */
    private void startCamera() {
        if (prefs.getKey() == null || prefs.getKey().length() == 0) {
            log("拍照识别要走 AI 视觉接口：先在「2. AI 接口」填 Base URL 和 API Key，点保存，再点测试连通");
            return;
        }
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        try {
            if (i.resolveActivity(getPackageManager()) == null) {
                log("这台设备没找到可用的相机 App");
                return;
            }
        } catch (Throwable ignored) {
        }
        File f = new File(SimpleFileProvider.dir(this), "shot.jpg");
        photoFile = f;
        i.putExtra(MediaStore.EXTRA_OUTPUT, SimpleFileProvider.uriFor(this, f));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PHOTO);
        } catch (Throwable t) {
            log("打不开相机：" + t.getMessage());
        }
    }

    /** 压到长边 maxSide，避免 base64 过大被接口拒 */
    private byte[] compress(File f, int maxSide, int quality) throws Exception {
        BitmapFactory.Options probe = new BitmapFactory.Options();
        probe.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
        int sample = 1;
        while (probe.outWidth > 0 && Math.max(probe.outWidth, probe.outHeight) / (sample * 2) > maxSide) {
            sample *= 2;
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        if (bm == null) {
            throw new Exception("照片读不出来");
        }
        int w = bm.getWidth();
        int h = bm.getHeight();
        float scale = Math.min(1f, maxSide / (float) Math.max(w, h));
        if (scale < 0.99f) {
            Bitmap s = Bitmap.createScaledBitmap(bm, Math.round(w * scale), Math.round(h * scale), true);
            if (s != bm) {
                bm.recycle();
            }
            bm = s;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        bm.recycle();
        return bos.toByteArray();
    }

    private void handlePhoto(final File f) {
        photoBox.setVisibility(View.VISIBLE);
        tvPhotoQ.setText("正在识别照片里的题目…");
        tvPhotoA.setText("");
        tvPhotoNote.setText("");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final byte[] jpeg;
                try {
                    jpeg = compress(f, 1600, 86);
                } catch (Throwable t) {
                    final String m = t.getMessage() == null ? "照片处理失败" : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            tvPhotoQ.setText("照片处理失败：" + m);
                        }
                    });
                    return;
                }
                ai.ocr(prefs.getBase(), prefs.getKey(), prefs.getModel(), jpeg, prefs.getLockType(), new AiClient.Cb() {
                    @Override
                    public void onOk(final String text) {
                        onPhotoText(text);
                    }

                    @Override
                    public void onErr(final String msg) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                tvPhotoQ.setText("识别失败：" + msg);
                                tvPhotoA.setText("");
                                tvPhotoNote.setText("对准屏幕、避开反光和残影，或者换「智谱」按钮重建配置后再试");
                            }
                        });
                    }
                });
            }
        }).start();
    }

    /** OCR 出来的题面：先本地题库，没命中再问 AI */
    private void onPhotoText(final String text) {
        final String t = text == null ? "" : text.trim();
        final String lock = prefs.getLockType();
        if (t.length() == 0 || "NO_TEXT".equalsIgnoreCase(t)) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    tvPhotoQ.setText("照片里没认出题目文字");
                    tvPhotoA.setText("");
                    tvPhotoNote.setText("让题目占满画面、手机正对屏幕、避开发光和摩尔纹，再拍一张");
                }
            });
            return;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvPhotoQ.setText("识别到：" + t);
                tvPhotoA.setText("检索题库中…");
                tvPhotoNote.setText("");
            }
        });

        new Thread(new Runnable() {
            @Override
            public void run() {
                int count = 0;
                Matcher.MatchResult mr = new Matcher.MatchResult();
                List<Matcher.MatchResult> top3 = null;
                try {
                    List<QuestionBank.Item> all = QuestionBank.get(MainActivity.this).all();
                    count = all.size();
                    String qType = lock.isEmpty() ? Matcher.typeOf(t) : lock;
                    mr = Matcher.findBest(all, t, t, qType, !lock.isEmpty());
                    top3 = Matcher.findTop3(all, t, t, qType, !lock.isEmpty());
                } catch (Throwable ignored) {
                }

                final double fBest = mr.best;
                final String fAns = mr.answer;
                final String fQ = mr.question;
                final int fCount = count;
                final boolean fAmbiguous = mr.ambiguous;
                final List<Matcher.MatchResult> fTop3 = top3;
                float threshold = prefs.getThreshold();
                double gate = Math.max(0.34, threshold - 0.2);

                // 题库命中（本地相似度达到阈值）：答案严格取自题库
                if (fAns != null && fBest >= threshold) {
                    final int pct = (int) Math.round(fBest * 100);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            showPhotoAnswer(fAns, ("题库命中 · 相似度 " + pct + "% · 共 " + fCount + " 条")
                                    + (fAmbiguous ? " · 有相似题请注意题型" : ""),
                                    fBest >= threshold && !fAmbiguous ? null : fQ);
                        }
                    });
                    return;
                }

                // 分数够看但没到阈值：用 AI 二次确认是否同一题（按 v1.38 设置，不加开关门控）
                if (fAns != null && fBest >= gate) {
                    final int pct = (int) Math.round(fBest * 100);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            tvPhotoA.setText("检索中…");
                            tvPhotoNote.setText("本地近似 " + pct + "%，正请智谱判断是否同一题…");
                        }
                    });
                    ai.aiCompare(prefs.getBase(), prefs.getKey(), prefs.getModel(), t, fQ,
                            new AiClient.Cb() {
                                @Override
                                public void onOk(final String aiSay) {
                                    final boolean same = aiSay != null
                                            && aiSay.trim().toUpperCase().contains("YES");
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (same) {
                                                showPhotoAnswer(fAns,
                                                        "题库命中（AI 确认同题） · 相似度 " + pct + "% · 共 " + fCount + " 条",
                                                        fQ);
                                            } else {
                                                showPhotoAnswer(fAns,
                                                        "题库近似 " + pct + "%（AI 未确认同题，核对一下） · 共 " + fCount + " 条"
                                                                + (fAmbiguous ? " · 有相似题请注意题型" : ""),
                                                        fQ);
                                                tvPhotoNote.setText(tvPhotoNote.getText()
                                                        + "\n参考候选：" + buildTop3Candidates(fTop3));
                                            }
                                        }
                                    });
                                }

                                @Override
                                public void onErr(final String msg) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            showPhotoAnswer(fAns,
                                                    "题库近似 " + pct + "%（AI 确认失败：" + msg + "） · 共 "
                                                            + fCount + " 条", fQ);
                                            tvPhotoNote.setText(tvPhotoNote.getText()
                                                    + "\n参考候选：" + buildTop3Candidates(fTop3));
                                        }
                                    });
                                }
                            });
                    return;
                }

                // 题库未命中：AI 推测答案（按 v1.38 设置，不加开关门控）
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        tvPhotoA.setText("题库没命中，问 AI…");
                        tvPhotoNote.setText("库里 " + fCount + " 条，最高相似度 " + Math.round(fBest * 100) + "%\n"
                                + buildTop3Candidates(fTop3));
                    }
                });

                ai.answer(prefs.getBase(), prefs.getKey(), prefs.getModel(), t,
                        lock.isEmpty() ? Matcher.typeOf(t) : lock, new AiClient.Cb() {
                    @Override
                    public void onOk(final String ans) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                showPhotoAnswer(ans, "AI 推测（题库未命中）", null);
                            }
                        });
                    }

                    @Override
                    public void onErr(final String msg) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                tvPhotoA.setText("未命中");
                                tvPhotoNote.setText("题库没这条，AI 也失败了：" + msg);
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private void showPhotoAnswer(String raw, String why, String bankQuestion) {
        AnswerFormat f = AnswerFormat.of(raw);
        tvPhotoA.setText(f.main);
        StringBuilder sb = new StringBuilder(why == null ? "" : why);
        if (bankQuestion != null && bankQuestion.length() > 0) {
            sb.append("\n题库原文：").append(shorten(bankQuestion, 60));
        }
        if (f.note != null && f.note.length() > 0) {
            sb.append("\n").append(shorten(f.note, 120));
        }
        tvPhotoNote.setText(sb.toString().trim());
        log("拍照查题：" + shorten(f.main, 30));
    }

    /** 把 Top-3 候选格式化成可滚动展示的文本，供多点对比。 */
    private String buildTop3Candidates(List<Matcher.MatchResult> top3) {
        if (top3 == null || top3.isEmpty()) {
            return "题库暂无可对比条目";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < top3.size(); i++) {
            Matcher.MatchResult mr = top3.get(i);
            if (mr == null || mr.answer == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append(String.format("第%d条 %d%%：%s", i + 1,
                    (int) Math.round(mr.best * 100), Matcher.cut(mr.question, 30)));
            sb.append("  答案：").append(AnswerFormat.of(mr.answer).letter);
        }
        if (sb.length() == 0) {
            return "题库暂无可对比条目";
        }
        return sb.toString();
    }

    private void save() {
        prefs.setBase(etBase.getText().toString().trim());
        prefs.setKey(etKey.getText().toString().trim());
        String model = etModel.getText().toString().trim();
        prefs.setModel(model.length() == 0 ? "gpt-4o-mini" : model);
    }

    /** 用智谱 AI 逐条标准化题库题目（去题号、去题型标签），写回 normq 列，供精准匹配用 */
    private void aiEnhanceBank() {
        final List<QuestionBank.Item> all = QuestionBank.get(MainActivity.this).all();
        final List<QuestionBank.Item> todo = new ArrayList<QuestionBank.Item>();
        for (QuestionBank.Item it : all) {
            boolean need = it.normQ == null || it.normQ.length() == 0
                    || it.normQ.equals(Matcher.norm(it.q));
            if (need) {
                todo.add(it);
            }
        }
        if (todo.isEmpty()) {
            log("题库题干已全部标准化，无需再加强");
            return;
        }
        final int total = todo.size();
        final int[] done = {0};
        log("AI 加强题库：0/" + total + " 已标准化");
        btnAiEnhance.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (final QuestionBank.Item it : todo) {
                    boolean need = it.normQ == null || it.normQ.length() == 0
                            || it.normQ.equals(Matcher.norm(it.q));
                    if (!need) continue;
                    ai.aiNormalize(prefs.getBase(), prefs.getKey(), prefs.getModel(), it.q,
                            new AiClient.Cb() {
                                @Override
                                public void onOk(final String raw) {
                                    try {
                                        JSONObject o = new JSONObject(raw);
                                        String normQ = o.optString("q", "").trim();
                                        String type = o.optString("type", "").trim();
                                        if (normQ.length() > 0) {
                                            if (type.length() > 0) {
                                                // AI 识别出的题型优先级高于本地推断
                                                ContentValues cv = new ContentValues();
                                                cv.put("type", type);
                                                SQLiteDatabase db = QuestionBank.get(MainActivity.this).getWritableDatabase();
                                                db.update("q", cv, "id=?", new String[]{String.valueOf(it.id)});
                                            }
                                            QuestionBank.get(MainActivity.this).updateNormQ(it.id, normQ);
                                        }
                                    } catch (Throwable ignored) {
                                    }
                                    int d = ++done[0];
                                    final int fd = d;
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            log("AI 加强题库：" + fd + "/" + total + " 已标准化");
                                            if (fd >= total) {
                                                btnAiEnhance.setEnabled(true);
                                                log("AI 加强题库完成，共 " + total + " 条已标准化，匹配将更精准");
                                            }
                                        }
                                    });
                                }

                                @Override
                                public void onErr(final String msg) {
                                    int d = ++done[0];
                                    final int fd = d;
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            log("AI 加强题库：" + fd + "/" + total + "（部分条目跳过：" + msg + "）");
                                            if (fd >= total) {
                                                btnAiEnhance.setEnabled(true);
                                            }
                                        }
                                    });
                                }
                            });
                    // 串行处理，避免免费模型限流；每条间隔 400ms
                    try {
                        Thread.sleep(400);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }).start();
    }

    private boolean isZhipuBase(String base) {
        return base.contains("bigmodel.cn") || base.contains("z.ai");
    }

    private boolean isModelScopeBase(String base) {
        return base.contains("modelscope");
    }

    /** 先用当前模型测一次，不通时按平台逐个试候选视觉模型 */
    private void testWithFallback() {
        final String base = prefs.getBase();
        final String cur = prefs.getModel();
        log("正在测试 " + cur + " …");
        ai.test(base, prefs.getKey(), cur, new AiClient.Cb() {
            @Override
            public void onOk(String text) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        log("接口可用（" + prefs.getModel() + "），模型回复：" + text);
                    }
                });
            }

            @Override
            public void onErr(String msg) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isZhipuBase(base)) {
                            log("当前模型不通（" + msg + "），试智谱免费视觉模型…");
                            probeModels(AiClient.FREE_VISION_MODELS, 0);
                        } else if (isModelScopeBase(base)) {
                            log("当前模型不通（" + msg + "），试魔搭视觉模型…");
                            probeModels(AiClient.FREE_VISION_MODELS_MS, 0);
                        } else {
                            log("接口异常：" + msg);
                        }
                    }
                });
            }
        });
    }

    private void probeModels(final String[] list, final int idx) {
        if (idx >= list.length) {
            log("候选模型都试过了，没一个通：检查 Key 是否有效、账号是否已实名");
            return;
        }
        final String m = list[idx];
        log("试第 " + (idx + 1) + "/" + list.length + " 个：" + m);
        ai.test(prefs.getBase(), prefs.getKey(), m, new AiClient.Cb() {
            @Override
            public void onOk(String text) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        etModel.setText(m);
                        prefs.setModel(m);
                        log("找到可用模型：" + m + "（已自动填入并保存）");
                    }
                });
            }

            @Override
            public void onErr(String msg) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        probeModels(list, idx + 1);
                    }
                });
            }
        });
    }

    /** Toast 快捷方法 */
    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** 模型检测面板：逐个测试智谱免费文本/视觉模型，显示连通状态与耗时，可点选用 */
    private void showModelCheckDialog() {
        final String zhipuBase = "https://open.bigmodel.cn/api/paas/v4";
        // 组装候选：{模型名, 用途}
        final String[][] models = new String[][]{
                {"glm-4-flash", "文本·最快"},
                {"glm-4-flash-250414", "文本·快"},
                {"glm-z1-flash", "文本·推理"},
                {"glm-4.7-flash", "文本·较强"},
                {"glm-4v-flash", "视觉·稳定"},
                {"glm-4.1v-thinking-flash", "视觉·识题"},
                {"glm-4.6v-flash", "视觉·偶限流"}
        };

        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        final TextView[] rows = new TextView[models.length];
        for (int i = 0; i < models.length; i++) {
            TextView t = new TextView(this);
            t.setTextSize(14);
            t.setPadding(12, 18, 12, 18);
            t.setText("○ " + models[i][0] + "  [" + models[i][1] + "]  检测中…");
            t.setTag(i);
            rows[i] = t;
            list.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(list);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("智谱免费模型检测")
                .setMessage("逐个测试连接，点“选用”即填入模型框并保存（Base URL 会切到智谱）")
                .setView(sv)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();

        // 点击某一行选用已确认可用的模型
        for (int i = 0; i < models.length; i++) {
            final int idx = i;
            rows[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String text = rows[idx].getText().toString();
                    if (text.startsWith("✓")) {
                        String m = models[idx][0];
                        etBase.setText(zhipuBase);
                        etModel.setText(m);
                        prefs.setBase(zhipuBase);
                        prefs.setModel(m);
                        log("已选用模型：" + m + "（已保存）");
                        toast("已选用 " + m);
                        dlg.dismiss();
                    } else {
                        toast("该模型未通过检测，请选用带 ✓ 的");
                    }
                }
            });
        }

        // 逐个串行检测，避免并发触发限流
        checkModelsSequential(models, rows, zhipuBase, 0);
    }

    private void checkModelsSequential(final String[][] models, final TextView[] rows,
                                       final String base, final int idx) {
        if (idx >= models.length) return;
        final String model = models[idx][0];
        ai.testTimed(base, prefs.getKey(), model, new AiClient.ProbeCb() {
            @Override
            public void onResult(final boolean ok, final String text, final long ms) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        String mark = ok ? "✓" : "✗";
                        String low = text == null ? "" : text.toLowerCase();
                        String status;
                        if (ok) {
                            status = "可用 · " + ms + " ms";
                        } else if (low.contains("429") || low.contains("访问量过大") || low.contains("限流")) {
                            status = "限流中·稍后再试（免费模型，非付费）";
                        } else if (low.contains("余额") || low.contains("充值") || low.contains("1113")) {
                            status = "需付费·非免费模型";
                        } else if (low.contains("timeout") || low.contains("超时")) {
                            status = "超时·稍后再试";
                        } else {
                            status = "不可用（" + shorten(text, 32) + "）";
                        }
                        rows[idx].setText(mark + " " + model + "  [" + models[idx][1] + "]  " + status);
                        // 继续测下一个
                        checkModelsSequential(models, rows, base, idx + 1);
                    }
                });
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PICK) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                return;
            }
            final Uri uri = data.getData();
            log("正在解析题库…");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String msg;
                    try {
                        byte[] bytes = readUri(uri);
                        List<QuestionParser.Row> rows = QuestionParser.parse(bytes);
                        if (rows.isEmpty()) {
                            msg = "没解析出题目（" + QuestionParser.lastFormat
                                    + "）：xlsx 要保证有题目列和答案列；文本要检查分隔符（TAB / | / 答案：）";
                        } else if (isGarbled(rows)) {
                            msg = "⚠ 题库读出来是乱码（" + QuestionParser.lastFormat + "），没有导入。\n"
                                    + "请用 Excel / WPS 打开后「另存为」.xlsx，或导出 CSV(UTF-8) 再试";
                        } else {
                            int typeLike = 0;
                            for (int i = 0; i < rows.size(); i++) {
                                if (QuestionParser.isTypeWord(rows.get(i).q)) {
                                    typeLike++;
                                }
                            }
                            int n = QuestionBank.get(MainActivity.this).insertBatch(rows);
                            if (rows.size() > 10 && typeLike > rows.size() * 0.7) {
                                msg = "⚠ 题目列可能取错了：有 " + typeLike + " 条的「题目」是「单选题」这类题型词。"
                                        + "请检查表格是不是「题型 + 题目 + 答案」三列";
                            } else {
                                int typed = 0;
                                for (int i = 0; i < rows.size(); i++) {
                                    if (!rows.get(i).type.isEmpty()) {
                                        typed++;
                                    }
                                }
                                StringBuilder sb = new StringBuilder("已导入 " + n + " 条题目（"
                                        + QuestionParser.lastFormat + "）");
                                if (QuestionParser.lastLayout.length() > 0) {
                                    sb.append("\n列识别：").append(QuestionParser.lastLayout);
                                }
                                sb.append("\n题型列已识别 ").append(typed).append("/").append(rows.size()).append(" 条");
                                for (int i = 0; i < Math.min(2, rows.size()); i++) {
                                    QuestionParser.Row r = rows.get(i);
                                    sb.append("\n示例：").append(shorten(r.q, 26))
                                            .append(" → ").append(shorten(r.a, 18));
                                }
                                msg = sb.toString();
                            }
                        }
                    } catch (Throwable t) {
                        msg = "导入失败：" + t.getMessage();
                    }
                    final String m = msg;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            log(m);
                            refreshBank();
                        }
                    });
                }
            }).start();
            return;
        }
        if (requestCode == REQ_PICK_IMG) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                return;
            }
            final Uri uri = data.getData();
            photoBox.setVisibility(View.VISIBLE);
            tvPhotoQ.setText("正在读取图片…");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] bytes = readUri(uri);
                        File f = new File(SimpleFileProvider.dir(MainActivity.this), "pick.jpg");
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                        fos.write(bytes);
                        fos.close();
                        handlePhoto(f);
                    } catch (Throwable t) {
                        final String m = t.getMessage() == null ? "读图失败" : t.getMessage();
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                tvPhotoQ.setText("读图失败：" + m);
                            }
                        });
                    }
                }
            }).start();
            return;
        }
        if (requestCode == REQ_PHOTO) {
            if (resultCode != RESULT_OK) {
                log("你取消了拍照");
                return;
            }
            File f = photoFile;
            if (f == null || !f.exists() || f.length() < 1000) {
                log("相机没把照片写进来（有些 ROM 会拦），再拍一次；不行就换手机自带相机 App 拍完用「导入图片」");
                return;
            }
            handlePhoto(f);
            return;
        }
        if (requestCode == REQ_PROJ) {
            if (resultCode != RESULT_OK || data == null) {
                log("你取消了截屏授权");
                return;
            }
            startOverlay(resultCode, data);
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void startOverlay(int code, Intent data) {
        Intent s = new Intent(this, OverlayService.class);
        s.setAction(OverlayService.ACTION_START);
        s.putExtra(OverlayService.EXTRA_CODE, code);
        s.putExtra(OverlayService.EXTRA_DATA, data);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(s);
            } else {
                startService(s);
            }
            log("速查已启动，切到目标页面点悬浮窗上的「识别」");
        } catch (Throwable t) {
            log("启动失败：" + t.getMessage());
        }
    }

    private byte[] readUri(Uri uri) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new Exception("读不到文件");
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        return bos.toByteArray();
    }

    /** 题目里汉字太少、控制符太多，基本可以判定是乱码 */
    private static boolean isGarbled(List<QuestionParser.Row> rows) {
        int total = 0;
        int han = 0;
        int weird = 0;
        int n = Math.min(rows.size(), 200);
        for (int i = 0; i < n; i++) {
            String s = rows.get(i).q;
            for (int j = 0; j < s.length(); j++) {
                char c = s.charAt(j);
                total++;
                if (c >= 0x4E00 && c <= 0x9FFF) {
                    han++;
                } else if (c == '\uFFFD' || (c < 0x20 && c != '\n' && c != '\t' && c != '\r')) {
                    weird++;
                }
            }
        }
        if (total == 0) {
            return true;
        }
        if (n < 5) {
            return false;
        }
        if (weird > total * 0.05) {
            return true;
        }
        return (double) han / total < 0.30;
    }

    private static String shorten(String s, int max) {
        if (s == null) {
            return "";
        }
        String v = s.replace("\n", " ").trim();
        return v.length() <= max ? v : v.substring(0, max) + "…";
    }

    /** 导出诊断日志，供电脑端离线回放（ReplayTool）核验判定规则 */
    private void exportDiag() {
        try {
            if (Diag.file() == null) {
                Diag.init(getFilesDir());
            }
            File src = Diag.file();
            if (src == null || !src.exists() || src.length() == 0) {
                toast("还没有诊断日志，先在悬浮窗里识别几道题再来导出");
                return;
            }
            File dst = new File(SimpleFileProvider.dir(this), "diag.txt");
            copyDiag(src, dst);
            Uri uri = SimpleFileProvider.uriFor(this, dst);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, "题库助手诊断日志");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "导出诊断日志"));
            log("诊断日志已导出：" + dst.getName() + "（" + dst.length() + " 字节）");
        } catch (Throwable t) {
            toast("导出失败：" + t.getMessage());
        }
    }

    private static void copyDiag(File src, File dst) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private void refreshBank() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                QuestionBank bank = QuestionBank.get(MainActivity.this);
                int n = bank.count();
                String text;
                if (n == 0) {
                    text = "题库：未导入";
                } else {
                    List<QuestionBank.Item> head = bank.first(3);
                    StringBuilder sb = new StringBuilder("题库：共 " + n + " 条");
                    int typeLike = 0;
                    for (int i = 0; i < head.size(); i++) {
                        QuestionBank.Item it = head.get(i);
                        if (ColumnLayout.isTypeWord(it.q)) {
                            typeLike++;
                        }
                        sb.append("\n· ").append(shorten(it.q, 18))
                                .append(" → ").append(shorten(it.a, 10));
                    }
                    if (!head.isEmpty() && typeLike == head.size()) {
                        sb.append("\n⚠ 题目列取错了（存的都是题型词），清空题库后重新导入");
                    }
                    text = sb.toString();
                }
                final String t = text;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        tvBank.setText(t);
                    }
                });
            }
        }).start();
    }

    private void refreshPerm() {
        boolean overlayOk = false;
        try {
            overlayOk = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        boolean serviceRunning = OverlayService.running;
        if (overlayOk && serviceRunning) {
            tvPerm.setText("悬浮窗：已授权 · 速查：运行中");
            tvPerm.setTextColor(0xFF2E8B57);
        } else if (overlayOk) {
            tvPerm.setText("悬浮窗：已授权 · 速查：未启动");
            tvPerm.setTextColor(0xFF2E8B57);
        } else {
            tvPerm.setText("悬浮窗：未授权（点「授权悬浮窗」开启）");
            tvPerm.setTextColor(0xFFD14343);
        }
    }

    private void refreshToggle() {
        if (btnToggle != null) {
            btnToggle.setText(OverlayService.running ? "停止速查" : "启动速查");
        }
    }

    // ==================== 全自动答题（无障碍） ====================

    /** v1.36 起不再使用旧无障碍全自动入口，自动识别开关已移入速查悬浮窗 */
    private void bindAutoButtons() {
    }

    private void refreshAutoStatus() {
        if (tvAutoStatus == null) return;
        boolean overlayOk = Settings.canDrawOverlays(this);
        tvAutoStatus.setText(overlayOk
                ? "✓ 悬浮窗权限已就绪 · 点「启动速查」，在悬浮窗打开「自动识别」"
                : "首次使用请先给「题库助手」开启悬浮窗权限，再点「启动速查」");
        tvAutoStatus.setTextColor(overlayOk ? 0xFF1B5E20 : 0xFFD14343);
    }

    // ==================== 简易模式：为年纪大的同事准备 ====================

    /** 显示简化引导页：大标题、大说明、API Key 输入、"开始自动答题"大按钮 */
    private void showEasyGuide() {
        // 动态构建简易界面，避免新增 XML 文件
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        root.setBackgroundColor(0xFFFFFFFF);

        TextView title = new TextView(this);
        title.setText("题库助手");
        title.setTextSize(30);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(0xFF1A1A1A);
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("安装后给一次权限，打开软件后点「启动速查」，将题目对准悬浮窗点「识别」即可给出答案。\n\n第一步：填入您的智谱 API Key，点「保存」再「测试连通」。\n第二步：点「启动速查」并开启「悬浮窗」和「截屏」权限。\n之后切到题目页面，点悬浮窗上的「识别」查看答案。");
        desc.setTextSize(17);
        desc.setTextColor(0xFF555555);
        desc.setLineSpacing(4, 1.2f);
        root.addView(desc);

        View divider = new View(this);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 2));
        divider.setBackgroundColor(0xFFE6E6E6);
        root.addView(divider);

        TextView keyLabel = new TextView(this);
        keyLabel.setText("智谱 API Key");
        keyLabel.setTextSize(16);
        keyLabel.setTextColor(0xFF333333);
        root.addView(keyLabel);

        final EditText etEasyKey = new EditText(this);
        etEasyKey.setHint("例如：sk-xxxx...");
        etEasyKey.setTextSize(17);
        etEasyKey.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etEasyKey.setSingleLine(true);
        etEasyKey.setPadding(12, 12, 12, 12);
        root.addView(etEasyKey);

        final TextView tvEasyStatus = new TextView(this);
        tvEasyStatus.setTextSize(14);
        tvEasyStatus.setTextColor(0xFF888888);
        root.addView(tvEasyStatus);

        Button btnStart = new Button(this);
        btnStart.setText("启动速查");
        btnStart.setTextSize(20);
        btnStart.setPadding(0, 18, 0, 18);
        btnStart.setTextColor(0xFFFFFFFF);
        btnStart.setBackgroundColor(0xFF2F6FED);
        root.addView(btnStart);

        TextView tip = new TextView(this);
        tip.setText("若按钮点后无反应，请在系统设置里允许「悬浮窗/显示在其他应用上层」权限后重试。");
        tip.setTextSize(13);
        tip.setTextColor(0xFF999999);
        root.addView(tip);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);

        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String key = etEasyKey.getText().toString().trim();
                if (key.length() == 0) {
                    tvEasyStatus.setTextColor(0xFFFF4444);
                    tvEasyStatus.setText("请先填入 API Key");
                    return;
                }
                // 预填智谱免费视觉模型
                prefs.setBase("https://open.bigmodel.cn/api/paas/v4");
                prefs.setKey(key);
                prefs.setModel("glm-4v-flash");
                prefs.setThreshold(0.55f);
                prefs.setEasyMode(true);
                tvEasyStatus.setTextColor(0xFF2F6FED);
                tvEasyStatus.setText("配置已保存，正在申请权限…");
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    try {
                        startActivity(i);
                    } catch (Throwable t) {
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                        } catch (Throwable t2) {
                            log("打不开悬浮窗设置：" + t2.getMessage());
                        }
                    }
                    return;
                }
                try {
                    android.media.projection.MediaProjectionManager mpm =
                            (android.media.projection.MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                    startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ);
                } catch (Throwable t) {
                    log("发起截屏授权失败：" + t.getMessage());
                }
            }
        });
    }

    private void log(String s) {
        if (tvLog != null) {
            tvLog.setText(s);
        }
    }
}
