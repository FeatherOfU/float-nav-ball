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
        Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
        Method require = shizuku.getDeclaredMethod("requireService");
        require.setAccessible(true);
        Object service = require.invoke(null); // IShizukuService

        Method newProcess = service.getClass().getMethod(
                "newProcess", String[].class, String[].class, String.class);
        Object remote = newProcess.invoke(service,
                new String[]{"sh"}, null, null); // IRemoteProcess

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

    /** 结束 shell 会话。 */
    void close() {
        try { stdin.close(); } catch (Throwable ignored) {}
        try { process.destroy(); } catch (Throwable ignored) {}
    }
}
