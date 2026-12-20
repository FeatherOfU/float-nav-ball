package top.saymzx.floatnavball;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.projection.MediaProjection;
import android.os.Build;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 常规录屏的内录音频采集（Android 10+ AudioPlaybackCapture）。
 * 抓系统正在播放的声音 → MediaCodec 编 AAC → MediaMuxer 写成只有一条音频轨的临时 mp4，
 * 录完再由 ScreenRecordService 和视频临时文件合成最终 mp4。
 */
@TargetApi(Build.VERSION_CODES.Q)
public class ScreenAudioRecorder {

    private static final int SAMPLE_RATE = 44100;
    private static final int CHANNELS = 2;
    private static final int BIT_RATE = 128000;
    private static final int BUFFER_BYTES = 8192;

    private final MediaProjection projection;
    private final File outFile;
    private volatile boolean running = false;
    private volatile boolean success = false;
    private Thread thread;

    public ScreenAudioRecorder(MediaProjection projection, File outFile) {
        this.projection = projection;
        this.outFile = outFile;
    }

    public File file() { return outFile; }
    public boolean isSuccess() { return success; }

    public void start() {
        running = true;
        thread = new Thread(this::run, "screenrec-audio");
        thread.start();
    }

    /** 请求停止（不阻塞）。之后用 await() 等线程收尾。 */
    public void stop() { running = false; }

    /** 等采集线程收尾（含编码器 flush、封装）。 */
    public void await(long ms) {
        try { if (thread != null) thread.join(ms); } catch (Throwable ignored) {}
    }

    private void run() {
        AudioRecord ar = null;
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        boolean muxStarted = false;
        boolean ok = false;
        try {
            AudioPlaybackCaptureConfiguration cfg =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();
            int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            ar = new AudioRecord.Builder()
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf * 2, BUFFER_BYTES))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) return;

            MediaFormat fmt = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS);
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();

            muxer = new MediaMuxer(outFile.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            ar.startRecording();

            byte[] pcm = new byte[BUFFER_BYTES];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long frames = 0;
            int track = -1;
            boolean eosQueued = false;
            boolean done = false;

            while (!done) {
                if (running) {
                    int n = ar.read(pcm, 0, pcm.length);
                    if (n > 0) {
                        int idx = codec.dequeueInputBuffer(10000);
                        if (idx >= 0) {
                            ByteBuffer ib = codec.getInputBuffer(idx);
                            if (ib != null) {
                                ib.clear();
                                int m = Math.min(n, ib.remaining());
                                ib.put(pcm, 0, m);
                                codec.queueInputBuffer(idx, 0, m,
                                        frames * 1000000L / SAMPLE_RATE, 0);
                                frames += m / (2 * CHANNELS);
                            }
                        }
                    } else if (n < 0) {
                        running = false; // 读失败，收尾
                    }
                } else if (!eosQueued) {
                    int idx = codec.dequeueInputBuffer(10000);
                    if (idx >= 0) {
                        codec.queueInputBuffer(idx, 0, 0,
                                frames * 1000000L / SAMPLE_RATE,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        eosQueued = true;
                    }
                }

                while (true) {
                    int oi = codec.dequeueOutputBuffer(info, 0);
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxStarted) {
                            track = muxer.addTrack(codec.getOutputFormat());
                            muxer.start();
                            muxStarted = true;
                        }
                    } else if (oi >= 0) {
                        ByteBuffer ob = codec.getOutputBuffer(oi);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                        if (info.size > 0 && muxStarted && ob != null) {
                            ob.position(info.offset);
                            ob.limit(info.offset + info.size);
                            muxer.writeSampleData(track, ob, info);
                        }
                        codec.releaseOutputBuffer(oi, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) done = true;
                    } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break;
                    }
                }
            }
            ok = muxStarted;
        } catch (Throwable t) {
            ok = false;
        } finally {
            try { if (ar != null) { ar.stop(); ar.release(); } } catch (Throwable ignored) {}
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Throwable ignored) {}
            try {
                if (muxer != null) {
                    if (muxStarted) muxer.stop();
                    muxer.release();
                }
            } catch (Throwable ignored) {}
            success = ok;
            if (!ok) {
                try { outFile.delete(); } catch (Throwable ignored) {}
            }
        }
    }
}
