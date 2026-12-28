/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import vavi.image.heicdec.dav1d.Dav1dDecode;
import vavi.image.heicdec.dav1d.Dav1dHeaders;


/**
 * av1_dav1d.c -- AV1 still-image and sequence decode via pure Java dav1d.
 */
public final class HeicAv1 {

    private HeicAv1() {}

    public static final class Av1SequenceState {
        public final HeicContext ctx;
        public Dav1dHeaders.Dav1dContext decoder;
        public boolean configSent;

        public Av1SequenceState(HeicContext ctx) {
            this.ctx = ctx;
        }
    }

    public static void dav1dCtxClose(HeicContext ctx) {
        if (ctx == null || ctx.dav1dCtx == null) return;
        if (ctx.dav1dCtx instanceof Dav1dHeaders.Dav1dContext c) {
            Dav1dDecode.dav1d_close(c);
        }
        ctx.dav1dCtx = null;
    }

    private static int pictureToFrame(HeicContext ctx, Dav1dHeaders.Dav1dPicture pic, Heic.Frame out) {
        int w = pic.p.w;
        int h = pic.p.h;
        int bd = pic.p.bpc;
        if (w <= 0 || h <= 0) return -1;

        int chroma = switch (pic.p.layout) {
            case Dav1dHeaders.DAV1D_PIXEL_LAYOUT_I400 -> 0;
            case Dav1dHeaders.DAV1D_PIXEL_LAYOUT_I420 -> 1;
            case Dav1dHeaders.DAV1D_PIXEL_LAYOUT_I422 -> 2;
            case Dav1dHeaders.DAV1D_PIXEL_LAYOUT_I444 -> 3;
            default -> 1;
        };
        ctx.frameFree(out); // may be reused, e.g. for grid tiles
        if (ctx.frameAlloc(out, w, h, bd, chroma) != 0) return -1;

        out.fullRange = pic.seq_hdr != null && pic.seq_hdr.color_range != 0;
        if (pic.seq_hdr != null) {
            out.matrixCoeffs = pic.seq_hdr.mtrx;
            out.colorPrimaries = pic.seq_hdr.pri;
            out.transferCharacteristics = pic.seq_hdr.trc;
        }

        int yStride = pic.stride[0];
        int uvStride = pic.stride[1];
        short[] ys = pic.data[0];
        short[] us = pic.data[1];
        short[] vs = pic.data[2];

        for (int y = 0; y < h; y++) {
            System.arraycopy(ys, y * yStride, out.y, y * out.yStride, w);
        }
        if (chroma > 0 && us != null && vs != null && out.cb != null && out.cr != null) {
            int cw = out.cWidth, ch = out.cHeight;
            for (int y = 0; y < ch; y++) {
                System.arraycopy(us, y * uvStride, out.cb, y * out.cStride, cw);
                System.arraycopy(vs, y * uvStride, out.cr, y * out.cStride, cw);
            }
        }
        return 0;
    }

    private static Dav1dHeaders.Dav1dContext ensureDav1d(HeicContext ctx) {
        if (ctx.dav1dCtx instanceof Dav1dHeaders.Dav1dContext c) return c;

        Dav1dHeaders.Dav1dSettings settings = new Dav1dHeaders.Dav1dSettings();
        Dav1dDecode.dav1d_default_settings(settings);
        settings.n_threads = ctx.maxThreads;
        settings.apply_grain = 0;
        settings.max_frame_delay = 1;
        settings.all_layers = 0;
        if (ctx.limits.maxPixels > 0) {
            settings.frame_size_limit = (int) Math.min(ctx.limits.maxPixels, Integer.MAX_VALUE);
        }

        Dav1dHeaders.Dav1dContext c = Dav1dDecode.dav1d_open(settings);
        if (c == null) return null;
        ctx.dav1dCtx = c;
        return c;
    }

    public static Av1SequenceState sequenceNew(HeicContext ctx) {
        if (ctx == null) return null;
        Av1SequenceState state = new Av1SequenceState(ctx);
        Dav1dHeaders.Dav1dSettings settings = new Dav1dHeaders.Dav1dSettings();
        Dav1dDecode.dav1d_default_settings(settings);
        settings.n_threads = ctx.maxThreads;
        settings.apply_grain = 0;
        settings.max_frame_delay = 1;
        settings.all_layers = 0;
        if (ctx.limits.maxPixels > 0) {
            settings.frame_size_limit = (int) Math.min(ctx.limits.maxPixels, Integer.MAX_VALUE);
        }
        state.decoder = Dav1dDecode.dav1d_open(settings);
        if (state.decoder == null) {
            ctx.error(Heic.Severity.ERROR, "dav1d_open failed");
            return null;
        }
        return state;
    }

    public static void sequenceDestroy(Av1SequenceState state) {
        if (state == null) return;
        if (state.decoder != null) {
            Dav1dDecode.dav1d_close(state.decoder);
            state.decoder = null;
        }
    }

    private static int sequenceSendConfig(Av1SequenceState state, Heic.Av1c cfg) {
        if (state.configSent || cfg == null || cfg.configObus == null || cfg.configObus.length == 0) {
            state.configSent = true;
            return 0;
        }
        Dav1dHeaders.Dav1dData data = new Dav1dHeaders.Dav1dData();
        data.wrap(cfg.configObus, 0, cfg.configObus.length);
        int spins = 0;
        while (data.sz > 0 && spins++ < 32) {
            int res = Dav1dDecode.dav1d_send_data(state.decoder, data);
            if (res == 0) continue;
            if (res == Dav1dHeaders.DAV1D_ERR_EAGAIN) {
                Dav1dHeaders.Dav1dPicture pic = new Dav1dHeaders.Dav1dPicture();
                res = Dav1dDecode.dav1d_get_picture(state.decoder, pic);
                if (res == 0) {
                    pic.unref();
                    continue;
                }
            }
            data.unref();
            return -1;
        }
        if (data.sz > 0) {
            data.unref();
            return -1;
        }
        state.configSent = true;
        return 0;
    }

    private static int sequenceReceiveInternal(Av1SequenceState state, Heic.Frame out, int[] outSample) {
        if (state == null || state.decoder == null || out == null || outSample == null) return -1;
        Dav1dHeaders.Dav1dPicture pic = new Dav1dHeaders.Dav1dPicture();
        int res = Dav1dDecode.dav1d_get_picture(state.decoder, pic);
        if (res == Dav1dHeaders.DAV1D_ERR_EAGAIN) return 0;
        if (res != 0) {
            state.ctx.error(Heic.Severity.ERROR, "dav1d_get_picture failed (%d)", res);
            return -1;
        }
        long timestamp = pic.m.timestamp;
        if (timestamp < 0 || timestamp > 0xFFFF_FFFFL || pictureToFrame(state.ctx, pic, out) != 0) {
            pic.unref();
            state.ctx.frameFree(out);
            state.ctx.error(Heic.Severity.ERROR, "dav1d returned invalid sequence timestamp");
            return -1;
        }
        outSample[0] = (int) timestamp;
        pic.unref();
        return 1;
    }

    public static int sequenceSubmit(Av1SequenceState state, Heic.Av1c cfg,
                                     byte[] data, int dataOff, int len, int sampleIndex,
                                     Heic.Frame out, int[] outSample, Heic.Abort ab) {
        if (state == null || state.decoder == null || data == null || len <= 0 || out == null || outSample == null) {
            return -1;
        }
        if (Heic.Abort.check(ab) || sequenceSendConfig(state, cfg) != 0) {
            return -1;
        }
        Dav1dHeaders.Dav1dData input = new Dav1dHeaders.Dav1dData();
        input.wrap(data, dataOff, len);
        input.m.timestamp = sampleIndex & 0xFFFF_FFFFL;

        int spins = 0, got = 0;
        while (spins++ < 64) {
            if (Heic.Abort.check(ab)) break;
            int res = Dav1dDecode.dav1d_send_data(state.decoder, input);
            if (res == 0) {
                if (input.sz == 0) break;
                continue;
            }
            if (res != Dav1dHeaders.DAV1D_ERR_EAGAIN) break;
            if (got != 0) {
                state.ctx.error(Heic.Severity.ERROR, "dav1d sequence sample produced multiple pictures");
                break;
            }
            got = sequenceReceiveInternal(state, out, outSample);
            if (got < 0) break;
            if (got == 0) {
                state.ctx.error(Heic.Severity.ERROR, "dav1d stalled while submitting sequence sample");
                break;
            }
        }
        if (input.sz > 0) {
            input.unref();
            if (got > 0) state.ctx.frameFree(out);
            state.ctx.error(Heic.Severity.ERROR, "dav1d failed to submit sequence sample");
            return -1;
        }
        if (got != 0) return got;
        return sequenceReceiveInternal(state, out, outSample);
    }

    public static int sequenceReceive(Av1SequenceState state, Heic.Frame out,
                                      int[] outSample, Heic.Abort ab) {
        if (Heic.Abort.check(ab)) return -1;
        return sequenceReceiveInternal(state, out, outSample);
    }

    private static int sendAll(Dav1dHeaders.Dav1dContext c, Dav1dHeaders.Dav1dData pd) {
        while (pd.sz > 0) {
            int res = Dav1dDecode.dav1d_send_data(c, pd);
            if (res == 0) continue;
            if (res == Dav1dHeaders.DAV1D_ERR_EAGAIN) return 0;
            return res;
        }
        return 0;
    }

    public static int decode(HeicContext ctx, Heic.Av1c cfg,
                             byte[] data, int dataOff, int len,
                             Heic.Frame out, Heic.Abort ab) {
        if (ctx == null || data == null || len <= 0) return -1;
        if (Heic.Abort.check(ab)) return -1;

        Dav1dHeaders.Dav1dContext c = ensureDav1d(ctx);
        if (c == null) {
            ctx.error(Heic.Severity.ERROR, "dav1d_open failed");
            return -1;
        }

        Dav1dHeaders.Dav1dData dCfg = new Dav1dHeaders.Dav1dData();
        boolean haveCfg = false;
        if (cfg != null && cfg.configObus != null && cfg.configObus.length > 0) {
            dCfg.wrap(cfg.configObus, 0, cfg.configObus.length);
            haveCfg = true;
            if (sendAll(c, dCfg) < 0) {
                ctx.error(Heic.Severity.ERROR, "dav1d_send_data(config) failed");
                dCfg.unref();
                dav1dCtxClose(ctx);
                return -1;
            }
        }

        Dav1dHeaders.Dav1dData dSample = new Dav1dHeaders.Dav1dData();
        dSample.wrap(data, dataOff, len);

        Dav1dHeaders.Dav1dPicture pic = new Dav1dHeaders.Dav1dPicture();
        int rc = -1;
        boolean got = false;
        for (;;) {
            if (Heic.Abort.check(ab)) break;

            if (haveCfg && dCfg.sz > 0) {
                if (sendAll(c, dCfg) < 0) {
                    ctx.error(Heic.Severity.ERROR, "dav1d_send_data(config) failed");
                    dCfg.unref();
                    dSample.unref();
                    dav1dCtxClose(ctx);
                    return -1;
                }
            }
            if (dSample.sz > 0) {
                int res = sendAll(c, dSample);
                if (res < 0) {
                    ctx.error(Heic.Severity.ERROR, "dav1d_send_data failed (%d)", res);
                    dSample.unref();
                    if (haveCfg) dCfg.unref();
                    dav1dCtxClose(ctx);
                    return -1;
                }
            }

            int res = Dav1dDecode.dav1d_get_picture(c, pic);
            if (res == 0) {
                rc = pictureToFrame(ctx, pic, out);
                pic.unref();
                got = true;
                break;
            }
            if (res != Dav1dHeaders.DAV1D_ERR_EAGAIN) {
                ctx.error(Heic.Severity.ERROR, "dav1d_get_picture failed (%d)", res);
                dav1dCtxClose(ctx);
                c = null;
                break;
            }
            if (dSample.sz == 0 && (!haveCfg || dCfg.sz == 0)) {
                res = Dav1dDecode.dav1d_get_picture(c, pic);
                if (res == 0) {
                    rc = pictureToFrame(ctx, pic, out);
                    pic.unref();
                    got = true;
                }
                break;
            }
        }
        dSample.unref();
        if (haveCfg) dCfg.unref();

        if (!got) {
            ctx.error(Heic.Severity.ERROR, "dav1d produced no picture");
            rc = -1;
        }
        if (c != null) Dav1dDecode.dav1d_flush(c);
        return rc;
    }
}
