/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;


/**
 * Dav1dMsac — Port of dav1d msac.h and msac.c (Multi-symbol arithmetic coder).
 */
public final class Dav1dMsac {

    private Dav1dMsac() {}

    public static final int EC_PROB_SHIFT = 6;
    public static final int EC_MIN_PROB = 4;
    private static final int EC_WIN_SIZE = 64;

    public static final class MsacContext {
        public byte[] buf;
        public int buf_pos;
        public int buf_end;
        public long dif;
        public int rng;
        public int cnt;
        public boolean allow_update_cdf;
    }

    private static void ctx_refill(MsacContext s) {
        int buf_pos = s.buf_pos;
        int buf_end = s.buf_end;
        int c = EC_WIN_SIZE - s.cnt - 24;
        long dif = s.dif;
        do {
            if (buf_pos >= buf_end) {
                dif |= ~(~0xFFL << c);
                break;
            }
            dif |= (((long) (s.buf[buf_pos++] & 0xFF)) ^ 0xFFL) << c;
            c -= 8;
        } while (c >= 0);
        s.dif = dif;
        s.cnt = EC_WIN_SIZE - c - 24;
        s.buf_pos = buf_pos;
    }

    private static void ctx_norm(MsacContext s, long dif, int rng) {
        int d = 15 ^ (31 ^ Integer.numberOfLeadingZeros(rng));
        int cnt = s.cnt;
        s.dif = dif << d;
        s.rng = rng << d;
        s.cnt = cnt - d;
        if (Integer.compareUnsigned(cnt, d) < 0)
            ctx_refill(s);
    }

    public static void dav1d_msac_init(MsacContext s, byte[] data, int offset, int sz, boolean disable_cdf_update_flag) {
        s.buf = data;
        s.buf_pos = offset;
        s.buf_end = offset + sz;
        s.dif = 0;
        s.rng = 0x8000;
        s.cnt = -15;
        s.allow_update_cdf = !disable_cdf_update_flag;
        ctx_refill(s);
    }

    public static int dav1d_msac_decode_bool_equi(MsacContext s) {
        int r = s.rng;
        long dif = s.dif;
        int v = ((r >>> 8) << 7) + EC_MIN_PROB;
        long vw = ((long) v) << (EC_WIN_SIZE - 16);
        int ret = Long.compareUnsigned(dif, vw) >= 0 ? 1 : 0;
        dif -= ret * vw;
        v += ret * (r - 2 * v);
        ctx_norm(s, dif, v);
        return 1 - ret;
    }

    public static int dav1d_msac_decode_bool(MsacContext s, int f) {
        int r = s.rng;
        long dif = s.dif;
        int v = (((r >>> 8) * (f >>> EC_PROB_SHIFT)) >>> (7 - EC_PROB_SHIFT)) + EC_MIN_PROB;
        long vw = ((long) v) << (EC_WIN_SIZE - 16);
        int ret = Long.compareUnsigned(dif, vw) >= 0 ? 1 : 0;
        dif -= ret * vw;
        v += ret * (r - 2 * v);
        ctx_norm(s, dif, v);
        return 1 - ret;
    }

    public static int dav1d_msac_decode_symbol_adapt(MsacContext s, int[] cdf, int n_symbols) {
        int c = (int) (s.dif >>> (EC_WIN_SIZE - 16));
        int r = s.rng >>> 8;
        int u;
        int v = s.rng;
        int val = -1;

        do {
            val++;
            u = v;
            v = r * (cdf[val] >>> EC_PROB_SHIFT);
            v >>>= 7 - EC_PROB_SHIFT;
            v += EC_MIN_PROB * (n_symbols - val);
        } while (Integer.compareUnsigned(c, v) < 0);

        ctx_norm(s, s.dif - (((long) v) << (EC_WIN_SIZE - 16)), u - v);

        if (s.allow_update_cdf) {
            int count = cdf[n_symbols];
            int rate = 4 + (count >>> 4) + (n_symbols > 2 ? 1 : 0);
            int i = 0;
            for (; i < val; i++)
                cdf[i] += (32768 - cdf[i]) >> rate;
            for (; i < n_symbols; i++)
                cdf[i] -= cdf[i] >> rate;
            cdf[n_symbols] = count + (count < 32 ? 1 : 0);
        }

        return val;
    }

    public static int dav1d_msac_decode_symbol_adapt4(MsacContext s, int[] cdf, int n_symbols) {
        return dav1d_msac_decode_symbol_adapt(s, cdf, n_symbols);
    }

    public static int dav1d_msac_decode_symbol_adapt8(MsacContext s, int[] cdf, int n_symbols) {
        return dav1d_msac_decode_symbol_adapt(s, cdf, n_symbols);
    }

    public static int dav1d_msac_decode_symbol_adapt16(MsacContext s, int[] cdf, int n_symbols) {
        return dav1d_msac_decode_symbol_adapt(s, cdf, n_symbols);
    }

    public static int dav1d_msac_decode_bool_adapt(MsacContext s, int[] cdf) {
        int bit = dav1d_msac_decode_bool(s, cdf[0]);
        if (s.allow_update_cdf) {
            int count = cdf[1];
            int rate = 4 + (count >>> 4);
            if (bit != 0)
                cdf[0] += (32768 - cdf[0]) >> rate;
            else
                cdf[0] -= cdf[0] >> rate;
            cdf[1] = count + (count < 32 ? 1 : 0);
        }
        return bit;
    }

    public static int dav1d_msac_decode_hi_tok(MsacContext s, int[] cdf) {
        int tok_br = dav1d_msac_decode_symbol_adapt4(s, cdf, 3);
        int tok = 3 + tok_br;
        if (tok_br == 3) {
            tok_br = dav1d_msac_decode_symbol_adapt4(s, cdf, 3);
            tok = 6 + tok_br;
            if (tok_br == 3) {
                tok_br = dav1d_msac_decode_symbol_adapt4(s, cdf, 3);
                tok = 9 + tok_br;
                if (tok_br == 3)
                    tok = 12 + dav1d_msac_decode_symbol_adapt4(s, cdf, 3);
            }
        }
        return tok;
    }

    public static int dav1d_msac_decode_bools(MsacContext s, int n) {
        int v = 0;
        while (n-- > 0)
            v = (v << 1) | dav1d_msac_decode_bool_equi(s);
        return v;
    }

    public static int dav1d_msac_decode_uniform(MsacContext s, int n) {
        int l = Dav1dHeaders.ulog2(n) + 1;
        int m = (1 << l) - n;
        int v = dav1d_msac_decode_bools(s, l - 1);
        return Integer.compareUnsigned(v, m) < 0 ? v : (v << 1) - m + dav1d_msac_decode_bool_equi(s);
    }

    public static int dav1d_msac_decode_subexp(MsacContext s, int ref, int n, int k) {
        int a = 0;
        if (dav1d_msac_decode_bool_equi(s) != 0) {
            if (dav1d_msac_decode_bool_equi(s) != 0)
                k += dav1d_msac_decode_bool_equi(s) + 1;
            a = 1 << k;
        }
        int v = dav1d_msac_decode_bools(s, k) + a;
        return ref * 2 <= n ? Dav1dHeaders.inv_recenter(ref, v) :
                              n - 1 - Dav1dHeaders.inv_recenter(n - 1 - ref, v);
    }
}
