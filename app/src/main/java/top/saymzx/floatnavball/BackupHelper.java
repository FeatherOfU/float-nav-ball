package top.saymzx.floatnavball;

import android.content.Context;
import android.content.SharedPreferences;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 配置备份：把整个 SharedPreferences + 自定义背景图片打包成 zip / 还原。 */
public final class BackupHelper {

    public static final String PREFS_NAME = "float_nav_ball";
    private static final String PREFS_FILE = "prefs.xml";
    private static final String IMG_DIR = "images/";

    private BackupHelper() {}

    private static File prefsFile(Context ctx) {
        return new File(ctx.getFilesDir().getParentFile(), "shared_prefs/" + PREFS_NAME + ".xml");
    }

    private static File imageDir(Context ctx) {
        return new File(ctx.getFilesDir(), "appearance");
    }

    /** 导出：prefs.xml + images/* 写入 zip，返回输出文件。 */
    public static File export(Context ctx, File out) throws Exception {
        ZipOutputStream zos = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(out)));
        // 1) 偏好设置 XML
        File pf = prefsFile(ctx);
        if (pf.exists()) {
            putEntry(zos, PREFS_FILE, readAll(pf));
        }
        // 2) 自定义背景图
        File dir = imageDir(ctx);
        if (dir.exists()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile()) putEntry(zos, IMG_DIR + f.getName(), readAll(f));
                }
            }
        }
        zos.flush();
        zos.close();
        return out;
    }

    /** 导入：解压 images 到私有目录，解析 prefs.xml 全量覆盖 SharedPreferences。
     *  图片路径保持原文件名；导入完成后需调用方重启悬浮球服务/界面。 */
    public static void restore(Context ctx, File zip) throws Exception {
        // 先全部读入内存，再统一写，避免边解压边改路径出错
        byte[] prefsBytes = null;
        List<String> imgNames = new ArrayList<>();
        List<byte[]> imgDatas = new ArrayList<>();

        ZipFile zf = new ZipFile(zip);
        java.util.Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory()) continue;
            String name = e.getName();
            byte[] data = readAll(zf.getInputStream(e));
            if (PREFS_FILE.equals(name)) {
                prefsBytes = data;
            } else if (name.startsWith(IMG_DIR) && name.length() > IMG_DIR.length()) {
                String base = name.substring(IMG_DIR.length());
                // 只取文件名，防目录穿越
                base = new File(base).getName();
                imgNames.add(base);
                imgDatas.add(data);
            }
        }
        zf.close();

        // 1) 还原图片（保留原文件名）
        File dir = imageDir(ctx);
        if (!dir.exists()) dir.mkdirs();
        for (int i = 0; i < imgNames.size(); i++) {
            FileOutputStream fos = new FileOutputStream(new File(dir, imgNames.get(i)));
            fos.write(imgDatas.get(i));
            fos.close();
        }

        // 2) 全量覆盖 SharedPreferences
        if (prefsBytes != null) {
            String xml = new String(prefsBytes, StandardCharsets.UTF_8);
            applyPrefsXml(ctx, xml);
        }

        // 3) 清图片缓存，让新图立即生效
        ImageLoader.clearAll();
    }

    /** 解析 SharedPreferences XML，clear 后按类型写回（进程内缓存同步更新，服务监听器实时生效）。 */
    private static void applyPrefsXml(Context ctx, String xml) throws Exception {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
        p.setInput(new StringReader(xml));

        // 先解析成操作列表
        final class Op {
            String type, name, value;
            Set<String> set;
        }
        List<Op> ops = new ArrayList<>();
        int ev;
        while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (ev != XmlPullParser.START_TAG) continue;
            String tag = p.getName();
            if ("boolean".equals(tag) || "int".equals(tag) || "float".equals(tag) || "long".equals(tag)) {
                Op o = new Op();
                o.type = tag;
                o.name = p.getAttributeValue(null, "name");
                o.value = p.getAttributeValue(null, "value");
                ops.add(o);
            } else if ("string".equals(tag)) {
                String name = p.getAttributeValue(null, "name");
                if (name == null) continue; // set 内的 <string> 没有 name
                Op o = new Op();
                o.type = "string";
                o.name = name;
                o.value = p.nextText();
                ops.add(o);
            } else if ("set".equals(tag)) {
                Op o = new Op();
                o.type = "set";
                o.name = p.getAttributeValue(null, "name");
                o.set = new HashSet<>();
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    int e2 = p.getEventType();
                    if (e2 == XmlPullParser.END_TAG && "set".equals(p.getName())) break;
                    if (e2 == XmlPullParser.START_TAG && "string".equals(p.getName())) {
                        o.set.add(p.nextText());
                    }
                }
                ops.add(o);
            }
        }

        SharedPreferences.Editor ed = sp.edit().clear();
        for (Op o : ops) {
            if (o.name == null) continue;
            try {
                switch (o.type) {
                    case "boolean": ed.putBoolean(o.name, Boolean.parseBoolean(o.value)); break;
                    case "int":     ed.putInt(o.name, Integer.parseInt(o.value)); break;
                    case "float":   ed.putFloat(o.name, Float.parseFloat(o.value)); break;
                    case "long":    ed.putLong(o.name, Long.parseLong(o.value)); break;
                    case "string":  ed.putString(o.name, o.value); break;
                    case "set":     ed.putStringSet(o.name, o.set); break;
                }
            } catch (Throwable ignored) { }
        }
        ed.apply();
    }

    private static void putEntry(ZipOutputStream zos, String name, byte[] data) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(data);
        zos.closeEntry();
    }

    private static byte[] readAll(File f) throws Exception {
        return readAll(new FileInputStream(f));
    }

    private static byte[] readAll(InputStream in) throws Exception {
        BufferedInputStream bin = new BufferedInputStream(in);
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = bin.read(buf)) > 0) bos.write(buf, 0, n);
        bin.close();
        return bos.toByteArray();
    }
}
