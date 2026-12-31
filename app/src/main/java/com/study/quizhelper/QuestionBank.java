package com.study.quizhelper;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** 题库存储：SQLite 落盘 + 内存缓存，检索时只走内存 */
public class QuestionBank extends SQLiteOpenHelper {

    public static class Item {
        public final int id;
        public final String q;
        public final String a;
        public final String nq;
        /** 优先来自表格「题型」列，缺失时由题干与答案推断 */
        public final String type;
        /** AI 标准化后的标准题干（去题号、去题型标签），供精准匹配用 */
        public final String normQ;

        public Item(String q, String a, String nq) {
            this(0, q, a, nq, "", "");
        }

        public Item(String q, String a, String nq, String type) {
            this(0, q, a, nq, type, "");
        }

        public Item(String q, String a, String nq, String type, String normQ) {
            this(0, q, a, nq, type, normQ);
        }

        public Item(int id, String q, String a, String nq, String type, String normQ) {
            this.id = id;
            this.q = q;
            this.a = a;
            // 题库常常把选项内联在题干里；比对前先剥掉，避免 nq 带选项导致命中率腰斩
            String stemSrc = Matcher.removeInlineOptions(q);
            this.nq = stemSrc.equals(q) ? nq : Matcher.norm(stemSrc);
            this.type = Matcher.effectiveType(q, a, type);
            this.normQ = normQ == null ? "" : normQ;
        }
    }

    private static QuestionBank inst;

    private final List<Item> cache = new ArrayList<Item>();
    private boolean loaded = false;

    public static synchronized QuestionBank get(Context c) {
        if (inst == null) {
            inst = new QuestionBank(c.getApplicationContext());
        }
        return inst;
    }

    private QuestionBank(Context c) {
        super(c, "bank.db", null, 3);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE q (id INTEGER PRIMARY KEY AUTOINCREMENT, q TEXT NOT NULL, a TEXT NOT NULL, nq TEXT NOT NULL, type TEXT NOT NULL DEFAULT '', normq TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE INDEX idx_nq ON q (nq)");
        db.execSQL("CREATE INDEX idx_normq ON q (normq)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        // 保留已导入的题库，只补新列并按题干/答案回填
        if (oldV < 2) {
            db.execSQL("ALTER TABLE q ADD COLUMN type TEXT NOT NULL DEFAULT ''");
            Cursor c = db.rawQuery("SELECT id, q, a FROM q", null);
            try {
                while (c.moveToNext()) {
                    String t = Matcher.typeOf(c.getString(1), c.getString(2));
                    if (!t.isEmpty()) {
                        ContentValues cv = new ContentValues();
                        cv.put("type", t);
                        db.update("q", cv, "id=?", new String[]{String.valueOf(c.getInt(0))});
                    }
                }
            } finally {
                c.close();
            }
        }
        if (oldV < 3) {
            db.execSQL("ALTER TABLE q ADD COLUMN normq TEXT NOT NULL DEFAULT ''");
            Cursor c = db.rawQuery("SELECT id, q FROM q", null);
            try {
                while (c.moveToNext()) {
                    String nq = Matcher.norm(c.getString(1));
                    ContentValues cv = new ContentValues();
                    cv.put("normq", nq);
                    db.update("q", cv, "id=?", new String[]{String.valueOf(c.getInt(0))});
                }
            } finally {
                c.close();
            }
        }
    }

    public synchronized void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("q", null, null);
        cache.clear();
        loaded = true;
    }

    public synchronized int insertBatch(List<QuestionParser.Row> rows) {
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        SQLiteDatabase db = getWritableDatabase();
        int n = 0;
        db.beginTransaction();
        try {
            for (QuestionParser.Row r : rows) {
                ContentValues cv = new ContentValues();
                cv.put("q", r.q);
                cv.put("a", r.a);
                String stemSrc = Matcher.removeInlineOptions(r.q);
                cv.put("nq", Matcher.norm(stemSrc));
                cv.put("normq", Matcher.norm(stemSrc)); // AI 标准化后会再覆写
                cv.put("type", Matcher.effectiveType(r.q, r.a, r.type));
                db.insert("q", null, cv);
                n++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        loaded = false;
        return n;
    }

    public synchronized int count() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM q", null);
        int n = 0;
        try {
            if (c.moveToFirst()) {
                n = c.getInt(0);
            }
        } finally {
            c.close();
        }
        return n;
    }

    public synchronized List<Item> first(int n) {
        List<Item> list = new ArrayList<Item>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id, q, a, nq, type, normq FROM q LIMIT " + n, null);
        try {
            while (c.moveToNext()) {
                list.add(new Item(c.getInt(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)));
            }
        } finally {
            c.close();
        }
        return list;
    }

    public synchronized List<Item> all() {
        if (loaded) {
            return cache;
        }
        cache.clear();
        Cursor c = getReadableDatabase().rawQuery("SELECT id, q, a, nq, type, normq FROM q", null);
        try {
            while (c.moveToNext()) {
                cache.add(new Item(c.getInt(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)));
            }
        } finally {
            c.close();
        }
        loaded = true;
        return cache;
    }

    /** AI 标准化结果写回 normq 列 */
    public synchronized void updateNormQ(int id, String normQ) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("normq", normQ == null ? "" : normQ);
        db.update("q", cv, "id=?", new String[]{String.valueOf(id)});
        loaded = false; // 强制下次 all() 重新读
    }

    /** 返回所有 id，供 AI 标准化逐条处理时使用 */
    public synchronized List<Integer> allIds() {
        List<Integer> ids = new ArrayList<Integer>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id FROM q", null);
        try {
            while (c.moveToNext()) {
                ids.add(c.getInt(0));
            }
        } finally {
            c.close();
        }
        return ids;
    }

    /** 返回 normq 为空或等于 nq（尚未 AI 标准化）的条目 id，供 AI 加强题库选择处理 */
    public synchronized List<Integer> idsNeedingNorm() {
        List<Integer> ids = new ArrayList<Integer>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id, q, nq, normq FROM q", null);
        try {
            while (c.moveToNext()) {
                String nq = c.getString(2);
                String normq = c.getString(3);
                if (normq == null || normq.length() == 0 || normq.equals(nq)) {
                    ids.add(c.getInt(0));
                }
            }
        } finally {
            c.close();
        }
        return ids;
    }
}
