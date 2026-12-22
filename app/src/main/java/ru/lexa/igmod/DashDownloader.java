package ru.lexa.igmod;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Видео, у которого вместо прямой ссылки только DASH-манифест
 * (video_dash_manifest). В манифесте видео и звук -- отдельные дорожки, каждая
 * целым fMP4-файлом по BaseURL. Качаем лучшую видео- и лучшую аудиодорожку
 * во временные файлы и склеиваем MediaMuxer'ом в Movies/Instagram (через
 * MediaStore -- разрешение на память не нужно).
 *
 * MediaMuxer на Android 12 умеет mp4 только с H.264/HEVC + AAC и webm только с
 * VP8/VP9 + Opus/Vorbis. Рилсы часто бывают только в VP9 со звуком AAC, поэтому:
 *   - есть H.264/HEVC -- mp4, дорожки копируются как есть;
 *   - только VP9 -- webm: видео копируется, звук перекодируется AAC -> Opus 48 кГц.
 */
final class DashDownloader {

    private DashDownloader() {
    }

    static final class Track {
        String url;
        String codecs = "";
        long bandwidth = -1;
    }

    /** Лучшие дорожки: mp4Video (H.264/HEVC), vpVideo (VP8/VP9), audio (AAC); любые могут быть null. */
    static final class Picked {
        Track mp4Video;
        Track vpVideo;
        Track audio;
        String seen = "";
    }

    static Picked pick(String manifest) throws Exception {
        Picked r = new Picked();
        StringBuilder seen = new StringBuilder();
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new StringReader(manifest));
        String setType = "";
        String setCodecs = "";
        Track cur = null;
        String curType = "";
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String tag = p.getName();
                if ("AdaptationSet".equals(tag)) {
                    setType = typeOf(p.getAttributeValue(null, "contentType"),
                            p.getAttributeValue(null, "mimeType"));
                    String c = p.getAttributeValue(null, "codecs");
                    setCodecs = c == null ? "" : c;
                } else if ("Representation".equals(tag)) {
                    cur = new Track();
                    String bw = p.getAttributeValue(null, "bandwidth");
                    cur.bandwidth = bw == null ? 0 : Long.parseLong(bw);
                    String t = typeOf(null, p.getAttributeValue(null, "mimeType"));
                    curType = t.isEmpty() ? setType : t;
                    String c = p.getAttributeValue(null, "codecs");
                    cur.codecs = c == null ? setCodecs : c;
                } else if ("BaseURL".equals(tag) && cur != null) {
                    cur.url = p.nextText().trim();
                    seen.append(curType).append(':').append(cur.codecs).append('@')
                            .append(cur.bandwidth).append(' ');
                    String c = cur.codecs.toLowerCase();
                    if ("video".equals(curType)) {
                        if (c.startsWith("avc") || c.startsWith("hvc") || c.startsWith("hev")) {
                            r.mp4Video = better(r.mp4Video, cur);
                        } else if (c.startsWith("vp09") || c.startsWith("vp9") || c.startsWith("vp8")) {
                            r.vpVideo = better(r.vpVideo, cur);
                        }
                    } else if ("audio".equals(curType) && (c.isEmpty() || c.startsWith("mp4a"))) {
                        r.audio = better(r.audio, cur);
                    }
                }
            } else if (ev == XmlPullParser.END_TAG && "Representation".equals(p.getName())) {
                cur = null;
            }
        }
        r.seen = seen.toString();
        return r;
    }

    private static Track better(Track a, Track b) {
        return a == null || b.bandwidth > a.bandwidth ? b : a;
    }

    private static String typeOf(String contentType, String mime) {
        if (contentType != null) {
            return contentType;
        }
        if (mime != null && mime.startsWith("video")) {
            return "video";
        }
        if (mime != null && mime.startsWith("audio")) {
            return "audio";
        }
        return "";
    }

    /** Качает и склеивает; результат -- Movies/Instagram/{@code base}.mp4 или .webm. Возвращает имя. */
    static String save(Context ctx, String manifest, String base) throws Exception {
        Picked t = pick(manifest);
        boolean webm = t.mp4Video == null;
        Track video = webm ? t.vpVideo : t.mp4Video;
        if (video == null) {
            throw new IllegalStateException("no usable video track in manifest: " + t.seen);
        }
        String name = base + (webm ? ".webm" : ".mp4");
        File dir = new File(ctx.getCacheDir(), "igmod-dash");
        dir.mkdirs();
        File v = new File(dir, name + ".v");
        File a = t.audio == null ? null : new File(dir, name + ".a");
        try {
            fetch(video.url, v);
            if (a != null) {
                fetch(t.audio.url, a);
            }
            ModuleEntry.Log.i("download: dash video " + video.codecs + " " + video.bandwidth + " bps"
                    + (a == null ? ", no audio" : ", audio " + t.audio.codecs + " " + t.audio.bandwidth
                    + " bps") + " -> " + name);

            ContentResolver cr = ctx.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Video.Media.MIME_TYPE, webm ? "video/webm" : "video/mp4");
            cv.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Instagram");
            cv.put(MediaStore.Video.Media.IS_PENDING, 1);
            Uri out = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
            if (out == null) {
                throw new IllegalStateException("MediaStore insert failed");
            }
            try (ParcelFileDescriptor fd = cr.openFileDescriptor(out, "rw")) {
                mux(v, a, fd, webm);
            } catch (Exception e) {
                cr.delete(out, null, null);
                throw e;
            }
            cv.clear();
            cv.put(MediaStore.Video.Media.IS_PENDING, 0);
            cr.update(out, cv, null, null);
            return name;
        } finally {
            v.delete();
            if (a != null) {
                a.delete();
            }
        }
    }

    private static void fetch(String url, File to) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(to)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
        } finally {
            c.disconnect();
        }
    }

    /** Закодированные сэмплы звука, готовые к записи в муксер. */
    private static final class Encoded {
        MediaFormat format;
        final List<byte[]> data = new ArrayList<>();
        final List<Long> pts = new ArrayList<>();
    }

    private static void mux(File video, File audio, ParcelFileDescriptor out, boolean webm) throws Exception {
        MediaExtractor ve = open(video);
        MediaExtractor ae = null;
        Encoded opus = null;
        if (audio != null) {
            ae = open(audio);
            if (webm) {
                opus = toOpus(ae);
                ae.release();
                ae = null;
            }
        }
        MediaMuxer muxer = new MediaMuxer(out.getFileDescriptor(), webm
                ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int vt = muxer.addTrack(ve.getTrackFormat(0));
            int at = -1;
            if (opus != null) {
                at = muxer.addTrack(opus.format);
            } else if (ae != null) {
                at = muxer.addTrack(ae.getTrackFormat(0));
            }
            muxer.start();
            copy(ve, muxer, vt);
            if (opus != null) {
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                for (int i = 0; i < opus.data.size(); i++) {
                    byte[] d = opus.data.get(i);
                    info.set(0, d.length, opus.pts.get(i), 0);
                    muxer.writeSampleData(at, ByteBuffer.wrap(d), info);
                }
            } else if (ae != null) {
                copy(ae, muxer, at);
            }
            muxer.stop();
        } finally {
            muxer.release();
            ve.release();
            if (ae != null) {
                ae.release();
            }
        }
    }

    private static MediaExtractor open(File f) throws Exception {
        MediaExtractor e = new MediaExtractor();
        e.setDataSource(f.getAbsolutePath());
        e.selectTrack(0);
        return e;
    }

    private static void copy(MediaExtractor from, MediaMuxer to, int track) {
        MediaFormat f = from.getTrackFormat(0);
        int size = f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)
                ? Math.max(f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), 1 << 20) : 4 << 20;
        ByteBuffer buf = ByteBuffer.allocate(size);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int n = from.readSampleData(buf, 0);
            if (n < 0) {
                break;
            }
            info.offset = 0;
            info.size = n;
            info.presentationTimeUs = from.getSampleTime();
            info.flags = (from.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            to.writeSampleData(track, buf, info);
            from.advance();
        }
    }

    // --- AAC -> Opus ------------------------------------------------------

    private static final int OPUS_RATE = 48000;
    private static final long TIMEOUT_US = 10000;

    /** Декодирует весь звук в PCM 16 бит, пересэмплирует в 48 кГц, кодирует в Opus. */
    private static Encoded toOpus(MediaExtractor ae) throws Exception {
        MediaFormat in = ae.getTrackFormat(0);
        int[] rateCh = {in.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                in.getInteger(MediaFormat.KEY_CHANNEL_COUNT)};
        byte[] pcm = decode(ae, in, rateCh);
        int channels = Math.min(rateCh[1], 2);
        short[] resampled = resample(pcm, rateCh[0], rateCh[1], channels);
        return encodeOpus(resampled, channels);
    }

    private static byte[] decode(MediaExtractor ae, MediaFormat in, int[] rateCh) throws Exception {
        MediaCodec dec = MediaCodec.createDecoderByType(in.getString(MediaFormat.KEY_MIME));
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        try {
            dec.configure(in, null, null, 0);
            dec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            while (true) {
                if (!inputDone) {
                    int ii = dec.dequeueInputBuffer(TIMEOUT_US);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = ae.readSampleData(b, 0);
                        if (n < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            dec.queueInputBuffer(ii, 0, n, ae.getSampleTime(), 0);
                            ae.advance();
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, TIMEOUT_US);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = dec.getOutputFormat();
                    rateCh[0] = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    rateCh[1] = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (oi >= 0) {
                    if (info.size > 0) {
                        ByteBuffer b = dec.getOutputBuffer(oi);
                        byte[] chunk = new byte[info.size];
                        b.position(info.offset);
                        b.get(chunk);
                        pcm.write(chunk);
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break;
                    }
                }
            }
        } finally {
            dec.release();
        }
        return pcm.toByteArray();
    }

    /** Линейная интерполяция; лишние каналы (больше двух) отбрасываются. */
    private static short[] resample(byte[] pcm, int srcRate, int srcCh, int dstCh) {
        ShortBuffer s = ByteBuffer.wrap(pcm).order(ByteOrder.nativeOrder()).asShortBuffer();
        int frames = s.remaining() / srcCh;
        short[] src = new short[frames * srcCh];
        s.get(src);
        long outFrames = (long) frames * OPUS_RATE / srcRate;
        short[] out = new short[(int) outFrames * dstCh];
        for (int i = 0; i < outFrames; i++) {
            double pos = (double) i * srcRate / OPUS_RATE;
            int i0 = (int) pos;
            int i1 = Math.min(i0 + 1, frames - 1);
            double frac = pos - i0;
            for (int c = 0; c < dstCh; c++) {
                int a = src[i0 * srcCh + c];
                int b = src[i1 * srcCh + c];
                out[i * dstCh + c] = (short) Math.round(a + (b - a) * frac);
            }
        }
        return out;
    }

    private static Encoded encodeOpus(short[] pcm, int channels) throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, OPUS_RATE, channels);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
        MediaCodec enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
        Encoded r = new Encoded();
        try {
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int pos = 0; // в сэмплах (short)
            boolean inputDone = false;
            while (true) {
                if (!inputDone) {
                    int ii = enc.dequeueInputBuffer(TIMEOUT_US);
                    if (ii >= 0) {
                        ByteBuffer b = enc.getInputBuffer(ii);
                        long pts = (long) (pos / channels) * 1_000_000L / OPUS_RATE;
                        int n = Math.min(b.remaining() / 2, pcm.length - pos);
                        n -= n % channels;
                        if (n <= 0) {
                            enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            b.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, pos, n);
                            enc.queueInputBuffer(ii, 0, n * 2, pts, 0);
                            pos += n;
                        }
                    }
                }
                int oi = enc.dequeueOutputBuffer(info, TIMEOUT_US);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    r.format = enc.getOutputFormat();
                } else if (oi >= 0) {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer b = enc.getOutputBuffer(oi);
                        byte[] d = new byte[info.size];
                        b.position(info.offset);
                        b.get(d);
                        r.data.add(d);
                        r.pts.add(info.presentationTimeUs);
                    }
                    enc.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break;
                    }
                }
            }
        } finally {
            enc.release();
        }
        if (r.format == null) {
            throw new IllegalStateException("opus encoder gave no output format");
        }
        return r;
    }
}
