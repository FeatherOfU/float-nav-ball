package top.saymzx.floatnavball;

import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Shizuku shell 通道（反射实现，兼容 api 13.x）：
 * 通过 Shizuku.requireService().newProcess() 起一个持久 sh 会话，
 * 之后往它的 stdin 写命令即可。全程用 Object + 反射，不直接依赖 aidl 类型。
 */
final class ShizukuShell {

    private final Object remoteProcess; // moe.shizuku.server.IRemoteProcess
    private final Process process;      // rikka.shizuku.ShizukuRemoteProcess
    private final OutputStream stdin;

    private ShizukuShell(Object remoteProcess, Process process) {
        this.remoteProcess = remoteProcess;
        this.process = process;
        this.stdin = process.getOutputStream();
    }

    /** Shizuku 是否可用（服务在跑且已授权本应用）。 */
    static boolean available() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Method ping = shizuku.getMethod("pingBinder");
            if (!(Boolean) ping.invoke(null)) return false;
            Method check = shizuku.getMethod("checkSelfPermission");
            int perm = (Integer) check.invoke(null);
            return perm == 0; // PackageManager.PERMISSION_GRANTED
        } catch (Throwable t) {
            android.util.Log.e("ShizukuShell", "available err", t);
            return false;
        }
    }

    /** 建立持久 shell 会话。失败抛异常。 */
    static ShizukuShell open() throws Exception {
        return openExec(new String[]{"sh"});
    }

    /** 以 shell 身份起任意命令的持久进程（spike 注入器用：app_process 跑我们的 dex）。 */
    static ShizukuShell openExec(String[] argv) throws Exception {
        Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
        Method require = shizuku.getDeclaredMethod("requireService");
        require.setAccessible(true);
        Object service = require.invoke(null); // IShizukuService

        Method newProcess = service.getClass().getMethod(
                "newProcess", String[].class, String[].class, String.class);
        Object remote = newProcess.invoke(service, argv, null, null); // IRemoteProcess

        Class<?> remoteProcClass = Class.forName("rikka.shizuku.ShizukuRemoteProcess");
        Constructor<?> ctor = remoteProcClass.getDeclaredConstructor(
                Class.forName("moe.shizuku.server.IRemoteProcess"));
        ctor.setAccessible(true);
        Process proc = (Process) ctor.newInstance(remote);
        android.util.Log.d("ShizukuShell", "open ok, proc=" + proc);
        return new ShizukuShell(remote, proc);
    }

    /** 往 shell 写一行命令并 flush。 */
    void write(String command) throws Exception {
        stdin.write((command + "\n").getBytes("UTF-8"));
        stdin.flush();
    }

    /** shell 会话的 stdout（给 getevent 这种持续输出用）。 */
    java.io.InputStream input() { return process.getInputStream(); }

    /** 结束 shell 会话。 */
    void close() {
        try { stdin.close(); } catch (Throwable ignored) {}
        try { process.destroy(); } catch (Throwable ignored) {}
    }

    /**
     * 一次性执行一条命令并等待结束，返回命令输出（含 stderr，若命令里重定向了的话）。
     * 写入后关掉 stdin：sh 执行完当前命令、读到 EOF 就自行退出。调用方必须放在后台线程。
     */
    static String exec(String command, long timeoutMs) throws Exception {
        final ShizukuShell sh = open();
        final java.io.InputStream in = sh.process.getInputStream();
        final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try {
            sh.write(command);
            try { sh.stdin.close(); } catch (Throwable ignored) {}
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = in.read(buf)) > 0) {
                        synchronized (bos) { bos.write(buf, 0, n); }
                    }
                } catch (Throwable ignored) {}
            }, "shizuku-read");
            reader.setDaemon(true);
            reader.start();
            reader.join(timeoutMs);
            try { in.close(); } catch (Throwable ignored) {}
            String out;
            synchronized (bos) { out = new String(bos.toByteArray(), "UTF-8"); }
            return out;
        } finally {
            sh.close();
        }
    }
}
