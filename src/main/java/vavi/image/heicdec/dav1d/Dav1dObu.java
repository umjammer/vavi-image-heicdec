/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.dav1d;

import java.util.Arrays;

import static vavi.image.heicdec.dav1d.Dav1dHeaders.*;


/**
 * Dav1dObu — Port of dav1d obu.h and obu.c.
 */
public final class Dav1dObu {

    private Dav1dObu() {}

    @FunctionalInterface
    public interface FrameSubmitter {
        int submitFrame(Dav1dContext c);
    }

    private static final Dav1dLoopfilterModeRefDeltas DEFAULT_MODE_REF_DELTAS = new Dav1dLoopfilterModeRefDeltas();
    static {
        DEFAULT_MODE_REF_DELTAS.mode_delta[0] = 0;
        DEFAULT_MODE_REF_DELTAS.mode_delta[1] = 0;
        byte[] rd = { 1, 0, 0, 0, -1, 0, -1, -1 };
        System.arraycopy(rd, 0, DEFAULT_MODE_REF_DELTAS.ref_delta, 0, 8);
    }

    private static int check_trailing_bits(GetBits gb, int strict_std_compliance) {
        int trailing_one_bit = dav1d_get_bit(gb);
        if (gb.error != 0) return DAV1D_ERR_EINVAL;
        if (strict_std_compliance == 0) return 0;
        if (trailing_one_bit == 0 || gb.state != 0) return DAV1D_ERR_EINVAL;

        int size = gb.ptr_end - gb.ptr;
        while (size > 0 && gb.data[gb.ptr + size - 1] == 0) size--;
        if (size != 0) return DAV1D_ERR_EINVAL;
        return 0;
    }

    private static int parse_seq_hdr(Dav1dSequenceHeader hdr, GetBits gb, int strict_std_compliance) {
        hdr.profile = dav1d_get_bits(gb, 3);
        if (hdr.profile > 2) return DAV1D_ERR_EINVAL;

        hdr.still_picture = dav1d_get_bit(gb);
        hdr.reduced_still_picture_header = dav1d_get_bit(gb);
        if (hdr.reduced_still_picture_header != 0 && hdr.still_picture == 0) return DAV1D_ERR_EINVAL;

        if (hdr.reduced_still_picture_header != 0) {
            hdr.num_operating_points = 1;
            hdr.operating_points[0].major_level = 2 + dav1d_get_bits(gb, 3);
            hdr.operating_points[0].minor_level = dav1d_get_bits(gb, 2);
            hdr.operating_points[0].initial_display_delay = 10;
        } else {
            hdr.timing_info_present = dav1d_get_bit(gb);
            if (hdr.timing_info_present != 0) {
                hdr.num_units_in_tick = dav1d_get_bits(gb, 32);
                hdr.time_scale = dav1d_get_bits(gb, 32);
                if (strict_std_compliance != 0 && (hdr.num_units_in_tick == 0 || hdr.time_scale == 0))
                    return DAV1D_ERR_EINVAL;
                hdr.equal_picture_interval = dav1d_get_bit(gb);
                if (hdr.equal_picture_interval != 0) {
                    int num_ticks = dav1d_get_vlc(gb);
                    if (num_ticks == -1) return DAV1D_ERR_EINVAL;
                    hdr.num_ticks_per_picture = num_ticks + 1;
                }
                hdr.decoder_model_info_present = dav1d_get_bit(gb);
                if (hdr.decoder_model_info_present != 0) {
                    hdr.encoder_decoder_buffer_delay_length = dav1d_get_bits(gb, 5) + 1;
                    hdr.num_units_in_decoding_tick = dav1d_get_bits(gb, 32);
                    if (strict_std_compliance != 0 && hdr.num_units_in_decoding_tick == 0)
                        return DAV1D_ERR_EINVAL;
                    hdr.buffer_removal_delay_length = dav1d_get_bits(gb, 5) + 1;
                    hdr.frame_presentation_delay_length = dav1d_get_bits(gb, 5) + 1;
                }
            }

            hdr.display_model_info_present = dav1d_get_bit(gb);
            hdr.num_operating_points = dav1d_get_bits(gb, 5) + 1;
            for (int i = 0; i < hdr.num_operating_points; i++) {
                Dav1dSequenceHeader.OperatingPoint op = hdr.operating_points[i];
                op.idc = dav1d_get_bits(gb, 12);
                if (op.idc != 0 && ((op.idc & 0xff) == 0 || (op.idc & 0xf00) == 0))
                    return DAV1D_ERR_EINVAL;
                op.major_level = 2 + dav1d_get_bits(gb, 3);
                op.minor_level = dav1d_get_bits(gb, 2);
                if (op.major_level > 3)
                    op.tier = dav1d_get_bit(gb);
                if (hdr.decoder_model_info_present != 0) {
                    op.decoder_model_param_present = dav1d_get_bit(gb);
                    if (op.decoder_model_param_present != 0) {
                        Dav1dSequenceHeader.OperatingParameterInfo opi = hdr.operating_parameter_info[i];
                        opi.decoder_buffer_delay = dav1d_get_bits(gb, hdr.encoder_decoder_buffer_delay_length);
                        opi.encoder_buffer_delay = dav1d_get_bits(gb, hdr.encoder_decoder_buffer_delay_length);
                        opi.low_delay_mode = dav1d_get_bit(gb);
                    }
                }
                if (hdr.display_model_info_present != 0)
                    op.display_model_param_present = dav1d_get_bit(gb);
                op.initial_display_delay = op.display_model_param_present != 0 ? dav1d_get_bits(gb, 4) + 1 : 10;
            }
        }

        hdr.width_n_bits = dav1d_get_bits(gb, 4) + 1;
        hdr.height_n_bits = dav1d_get_bits(gb, 4) + 1;
        hdr.max_width = dav1d_get_bits(gb, hdr.width_n_bits) + 1;
        hdr.max_height = dav1d_get_bits(gb, hdr.height_n_bits) + 1;

        if (hdr.reduced_still_picture_header == 0) {
            hdr.frame_id_numbers_present = dav1d_get_bit(gb);
            if (hdr.frame_id_numbers_present != 0) {
                hdr.delta_frame_id_n_bits = dav1d_get_bits(gb, 4) + 2;
                hdr.frame_id_n_bits = dav1d_get_bits(gb, 3) + hdr.delta_frame_id_n_bits + 1;
            }
        }

        hdr.sb128 = dav1d_get_bit(gb);
        hdr.filter_intra = dav1d_get_bit(gb);
        hdr.intra_edge_filter = dav1d_get_bit(gb);
        if (hdr.reduced_still_picture_header != 0) {
            hdr.screen_content_tools = DAV1D_ADAPTIVE;
            hdr.force_integer_mv = DAV1D_ADAPTIVE;
        } else {
            hdr.inter_intra = dav1d_get_bit(gb);
            hdr.masked_compound = dav1d_get_bit(gb);
            hdr.warped_motion = dav1d_get_bit(gb);
            hdr.dual_filter = dav1d_get_bit(gb);
            hdr.order_hint = dav1d_get_bit(gb);
            if (hdr.order_hint != 0) {
                hdr.jnt_comp = dav1d_get_bit(gb);
                hdr.ref_frame_mvs = dav1d_get_bit(gb);
            }
            hdr.screen_content_tools = dav1d_get_bit(gb) != 0 ? DAV1D_ADAPTIVE : dav1d_get_bit(gb);
            hdr.force_integer_mv = hdr.screen_content_tools != 0
                    ? (dav1d_get_bit(gb) != 0 ? DAV1D_ADAPTIVE : dav1d_get_bit(gb)) : 2;
            if (hdr.order_hint != 0)
                hdr.order_hint_n_bits = dav1d_get_bits(gb, 3) + 1;
        }
        hdr.super_res = dav1d_get_bit(gb);
        hdr.cdef = dav1d_get_bit(gb);
        hdr.restoration = dav1d_get_bit(gb);

        hdr.hbd = dav1d_get_bit(gb);
        if (hdr.profile == 2 && hdr.hbd != 0)
            hdr.hbd += dav1d_get_bit(gb);
        if (hdr.profile != 1)
            hdr.monochrome = dav1d_get_bit(gb);
        hdr.color_description_present = dav1d_get_bit(gb);
        if (hdr.color_description_present != 0) {
            hdr.pri = dav1d_get_bits(gb, 8);
            hdr.trc = dav1d_get_bits(gb, 8);
            hdr.mtrx = dav1d_get_bits(gb, 8);
        } else {
            hdr.pri = DAV1D_COLOR_PRI_UNKNOWN;
            hdr.trc = DAV1D_TRC_UNKNOWN;
            hdr.mtrx = DAV1D_MC_UNKNOWN;
        }

        if (hdr.monochrome != 0) {
            hdr.color_range = dav1d_get_bit(gb);
            hdr.layout = DAV1D_PIXEL_LAYOUT_I400;
            hdr.ss_hor = hdr.ss_ver = 1;
            hdr.chr = DAV1D_CHR_UNKNOWN;
        } else if (hdr.pri == DAV1D_COLOR_PRI_BT709 &&
                   hdr.trc == DAV1D_TRC_SRGB &&
                   hdr.mtrx == DAV1D_MC_IDENTITY) {
            hdr.layout = DAV1D_PIXEL_LAYOUT_I444;
            hdr.color_range = 1;
            if (hdr.profile != 1 && !(hdr.profile == 2 && hdr.hbd == 2))
                return DAV1D_ERR_EINVAL;
        } else {
            hdr.color_range = dav1d_get_bit(gb);
            switch (hdr.profile) {
                case 0:
                    hdr.layout = DAV1D_PIXEL_LAYOUT_I420;
                    hdr.ss_hor = hdr.ss_ver = 1;
                    break;
                case 1:
                    hdr.layout = DAV1D_PIXEL_LAYOUT_I444;
                    break;
                case 2:
                    if (hdr.hbd == 2) {
                        hdr.ss_hor = dav1d_get_bit(gb);
                        if (hdr.ss_hor != 0)
                            hdr.ss_ver = dav1d_get_bit(gb);
                    } else {
                        hdr.ss_hor = 1;
                    }
                    hdr.layout = hdr.ss_hor != 0
                            ? (hdr.ss_ver != 0 ? DAV1D_PIXEL_LAYOUT_I420 : DAV1D_PIXEL_LAYOUT_I422)
                            : DAV1D_PIXEL_LAYOUT_I444;
                    break;
            }
            hdr.chr = (hdr.ss_hor & hdr.ss_ver) != 0 ? dav1d_get_bits(gb, 2) : DAV1D_CHR_UNKNOWN;
        }
        if (strict_std_compliance != 0 && hdr.mtrx == DAV1D_MC_IDENTITY && hdr.layout != DAV1D_PIXEL_LAYOUT_I444)
            return DAV1D_ERR_EINVAL;
        if (hdr.monochrome == 0)
            hdr.separate_uv_delta_q = dav1d_get_bit(gb);

        hdr.film_grain_present = dav1d_get_bit(gb);
        return check_trailing_bits(gb, strict_std_compliance);
    }

    private static int read_frame_size(Dav1dContext c, GetBits gb, boolean use_ref) {
        Dav1dSequenceHeader seqhdr = c.seq_hdr;
        Dav1dFrameHeader hdr = c.frame_hdr;

        if (use_ref) {
            for (int i = 0; i < 7; i++) {
                if (dav1d_get_bit(gb) != 0) {
                    Dav1dThreadPicture ref = c.refs[hdr.refidx[i]].p;
                    if (ref.p.frame_hdr == null) return -1;
                    hdr.width[1] = ref.p.frame_hdr.width[1];
                    hdr.height = ref.p.frame_hdr.height;
                    if (hdr.width[1] > seqhdr.max_width || hdr.height > seqhdr.max_height) return -1;
                    hdr.render_width = ref.p.frame_hdr.render_width;
                    hdr.render_height = ref.p.frame_hdr.render_height;
                    hdr.super_res.enabled = (seqhdr.super_res != 0 && dav1d_get_bit(gb) != 0) ? 1 : 0;
                    if (hdr.super_res.enabled != 0) {
                        int d = hdr.super_res.width_scale_denominator = 9 + dav1d_get_bits(gb, 3);
                        hdr.width[0] = imax((hdr.width[1] * 8 + (d >> 1)) / d, imin(16, hdr.width[1]));
                    } else {
                        hdr.super_res.width_scale_denominator = 8;
                        hdr.width[0] = hdr.width[1];
                    }
                    return 0;
                }
            }
        }

        if (hdr.frame_size_override != 0) {
            hdr.width[1] = dav1d_get_bits(gb, seqhdr.width_n_bits) + 1;
            hdr.height = dav1d_get_bits(gb, seqhdr.height_n_bits) + 1;
            if (hdr.width[1] > seqhdr.max_width || hdr.height > seqhdr.max_height) return -1;
        } else {
            hdr.width[1] = seqhdr.max_width;
            hdr.height = seqhdr.max_height;
        }
        hdr.super_res.enabled = (seqhdr.super_res != 0 && dav1d_get_bit(gb) != 0) ? 1 : 0;
        if (hdr.super_res.enabled != 0) {
            int d = hdr.super_res.width_scale_denominator = 9 + dav1d_get_bits(gb, 3);
            hdr.width[0] = imax((hdr.width[1] * 8 + (d >> 1)) / d, imin(16, hdr.width[1]));
        } else {
            hdr.super_res.width_scale_denominator = 8;
            hdr.width[0] = hdr.width[1];
        }
        hdr.have_render_size = dav1d_get_bit(gb);
        if (hdr.have_render_size != 0) {
            hdr.render_width = dav1d_get_bits(gb, 16) + 1;
            hdr.render_height = dav1d_get_bits(gb, 16) + 1;
        } else {
            hdr.render_width = hdr.width[1];
            hdr.render_height = hdr.height;
        }
        return 0;
    }

    private static int tile_log2(int sz, int tgt) {
        int k;
        for (k = 0; (sz << k) < tgt; k++) ;
        return k;
    }

    private static int parse_frame_hdr(Dav1dContext c, GetBits gb) {
        Dav1dSequenceHeader seqhdr = c.seq_hdr;
        Dav1dFrameHeader hdr = c.frame_hdr;

        if (seqhdr.reduced_still_picture_header == 0)
            hdr.show_existing_frame = dav1d_get_bit(gb);
        if (hdr.show_existing_frame != 0) {
            hdr.existing_frame_idx = dav1d_get_bits(gb, 3);
            if (seqhdr.decoder_model_info_present != 0 && seqhdr.equal_picture_interval == 0)
                hdr.frame_presentation_delay = dav1d_get_bits(gb, seqhdr.frame_presentation_delay_length);
            if (seqhdr.frame_id_numbers_present != 0) {
                hdr.frame_id = dav1d_get_bits(gb, seqhdr.frame_id_n_bits);
                Dav1dFrameHeader ref_frame_hdr = c.refs[hdr.existing_frame_idx].p.p.frame_hdr;
                if (ref_frame_hdr == null || ref_frame_hdr.frame_id != hdr.frame_id) return DAV1D_ERR_EINVAL;
            }
            return 0;
        }

        if (seqhdr.reduced_still_picture_header != 0) {
            hdr.frame_type = DAV1D_FRAME_TYPE_KEY;
            hdr.show_frame = 1;
        } else {
            hdr.frame_type = dav1d_get_bits(gb, 2);
            hdr.show_frame = dav1d_get_bit(gb);
        }
        if (hdr.show_frame != 0) {
            if (seqhdr.decoder_model_info_present != 0 && seqhdr.equal_picture_interval == 0)
                hdr.frame_presentation_delay = dav1d_get_bits(gb, seqhdr.frame_presentation_delay_length);
            hdr.showable_frame = hdr.frame_type != DAV1D_FRAME_TYPE_KEY ? 1 : 0;
        } else {
            hdr.showable_frame = dav1d_get_bit(gb);
        }
        hdr.error_resilient_mode =
                ((hdr.frame_type == DAV1D_FRAME_TYPE_KEY && hdr.show_frame != 0) ||
                 hdr.frame_type == DAV1D_FRAME_TYPE_SWITCH ||
                 seqhdr.reduced_still_picture_header != 0 || dav1d_get_bit(gb) != 0) ? 1 : 0;

        hdr.disable_cdf_update = dav1d_get_bit(gb);
        hdr.allow_screen_content_tools = seqhdr.screen_content_tools == DAV1D_ADAPTIVE
                ? dav1d_get_bit(gb) : seqhdr.screen_content_tools;
        if (hdr.allow_screen_content_tools != 0)
            hdr.force_integer_mv = seqhdr.force_integer_mv == DAV1D_ADAPTIVE
                    ? dav1d_get_bit(gb) : seqhdr.force_integer_mv;
        if (IS_KEY_OR_INTRA(hdr))
            hdr.force_integer_mv = 1;

        if (seqhdr.frame_id_numbers_present != 0)
            hdr.frame_id = dav1d_get_bits(gb, seqhdr.frame_id_n_bits);

        if (seqhdr.reduced_still_picture_header == 0)
            hdr.frame_size_override = hdr.frame_type == DAV1D_FRAME_TYPE_SWITCH ? 1 : dav1d_get_bit(gb);

        if (seqhdr.order_hint != 0)
            hdr.frame_offset = dav1d_get_bits(gb, seqhdr.order_hint_n_bits);
        hdr.primary_ref_frame = (hdr.error_resilient_mode == 0 && IS_INTER_OR_SWITCH(hdr))
                ? dav1d_get_bits(gb, 3) : DAV1D_PRIMARY_REF_NONE;

        if (seqhdr.decoder_model_info_present != 0) {
            hdr.buffer_removal_time_present = dav1d_get_bit(gb);
            if (hdr.buffer_removal_time_present != 0) {
                for (int i = 0; i < seqhdr.num_operating_points; i++) {
                    Dav1dSequenceHeader.OperatingPoint seqop = seqhdr.operating_points[i];
                    if (seqop.decoder_model_param_present != 0) {
                        int in_temporal_layer = (seqop.idc >> hdr.temporal_id) & 1;
                        int in_spatial_layer = (seqop.idc >> (hdr.spatial_id + 8)) & 1;
                        if (seqop.idc == 0 || (in_temporal_layer != 0 && in_spatial_layer != 0))
                            hdr.operating_points_buffer_removal_time[i] = dav1d_get_bits(gb, seqhdr.buffer_removal_delay_length);
                    }
                }
            }
        }

        if (IS_KEY_OR_INTRA(hdr)) {
            hdr.refresh_frame_flags = (hdr.frame_type == DAV1D_FRAME_TYPE_KEY && hdr.show_frame != 0)
                    ? 0xff : dav1d_get_bits(gb, 8);
            if (hdr.refresh_frame_flags != 0xff && hdr.error_resilient_mode != 0 && seqhdr.order_hint != 0) {
                for (int i = 0; i < 8; i++) dav1d_get_bits(gb, seqhdr.order_hint_n_bits);
            }
            if (c.strict_std_compliance != 0 && hdr.frame_type == DAV1D_FRAME_TYPE_INTRA && hdr.refresh_frame_flags == 0xff)
                return DAV1D_ERR_EINVAL;
            if (read_frame_size(c, gb, false) < 0) return DAV1D_ERR_EINVAL;
            if (hdr.allow_screen_content_tools != 0 && hdr.width[0] == hdr.width[1])
                hdr.allow_intrabc = dav1d_get_bit(gb);
        } else {
            hdr.refresh_frame_flags = hdr.frame_type == DAV1D_FRAME_TYPE_SWITCH ? 0xff : dav1d_get_bits(gb, 8);
            if (hdr.error_resilient_mode != 0 && seqhdr.order_hint != 0) {
                for (int i = 0; i < 8; i++) dav1d_get_bits(gb, seqhdr.order_hint_n_bits);
            }
            if (seqhdr.order_hint != 0) {
                hdr.frame_ref_short_signaling = dav1d_get_bit(gb);
                if (hdr.frame_ref_short_signaling != 0) {
                    hdr.refidx[0] = dav1d_get_bits(gb, 3);
                    hdr.refidx[1] = hdr.refidx[2] = -1;
                    hdr.refidx[3] = dav1d_get_bits(gb, 3);

                    int[] frame_offset = new int[8];
                    int earliest_ref = -1, earliest_offset = Integer.MAX_VALUE;
                    for (int i = 0; i < 8; i++) {
                        Dav1dFrameHeader refhdr = c.refs[i].p.p.frame_hdr;
                        if (refhdr == null) return DAV1D_ERR_EINVAL;
                        int diff = Dav1dEnv.get_poc_diff(seqhdr.order_hint_n_bits, refhdr.frame_offset, hdr.frame_offset);
                        frame_offset[i] = diff;
                        if (diff < earliest_offset) {
                            earliest_offset = diff;
                            earliest_ref = i;
                        }
                    }
                    frame_offset[hdr.refidx[0]] = Integer.MIN_VALUE;
                    frame_offset[hdr.refidx[3]] = Integer.MIN_VALUE;

                    int refidx = -1;
                    for (int i = 0, latest_offset = 0; i < 8; i++) {
                        int hint = frame_offset[i];
                        if (hint >= latest_offset) {
                            latest_offset = hint;
                            refidx = i;
                        }
                    }
                    if (refidx >= 0) frame_offset[refidx] = Integer.MIN_VALUE;
                    hdr.refidx[6] = refidx;

                    for (int i = 4; i < 6; i++) {
                        int eo = 255;
                        refidx = -1;
                        for (int j = 0; j < 8; j++) {
                            int hint = frame_offset[j];
                            if (Integer.compareUnsigned(hint, eo) < 0) {
                                eo = hint;
                                refidx = j;
                            }
                        }
                        if (refidx >= 0) frame_offset[refidx] = Integer.MIN_VALUE;
                        hdr.refidx[i] = refidx;
                    }

                    for (int i = 1; i < 7; i++) {
                        refidx = hdr.refidx[i];
                        if (refidx < 0) {
                            int lo = ~255;
                            for (int j = 0; j < 8; j++) {
                                int hint = frame_offset[j];
                                if (Integer.compareUnsigned(hint, lo) >= 0) {
                                    lo = hint;
                                    refidx = j;
                                }
                            }
                            if (refidx >= 0) frame_offset[refidx] = Integer.MIN_VALUE;
                            hdr.refidx[i] = refidx >= 0 ? refidx : earliest_ref;
                        }
                    }
                }
            }
            for (int i = 0; i < 7; i++) {
                if (hdr.frame_ref_short_signaling == 0)
                    hdr.refidx[i] = dav1d_get_bits(gb, 3);
                if (seqhdr.frame_id_numbers_present != 0) {
                    int delta_ref_frame_id = dav1d_get_bits(gb, seqhdr.delta_frame_id_n_bits) + 1;
                    int ref_frame_id = (hdr.frame_id + (1 << seqhdr.frame_id_n_bits) - delta_ref_frame_id) & ((1 << seqhdr.frame_id_n_bits) - 1);
                    Dav1dFrameHeader ref_frame_hdr = c.refs[hdr.refidx[i]].p.p.frame_hdr;
                    if (ref_frame_hdr == null || ref_frame_hdr.frame_id != ref_frame_id) return DAV1D_ERR_EINVAL;
                }
            }
            boolean use_ref = hdr.error_resilient_mode == 0 && hdr.frame_size_override != 0;
            if (read_frame_size(c, gb, use_ref) < 0) return DAV1D_ERR_EINVAL;
            if (hdr.force_integer_mv == 0)
                hdr.hp = dav1d_get_bit(gb);
            hdr.subpel_filter_mode = dav1d_get_bit(gb) != 0 ? DAV1D_FILTER_SWITCHABLE : dav1d_get_bits(gb, 2);
            hdr.switchable_motion_mode = dav1d_get_bit(gb);
            if (hdr.error_resilient_mode == 0 && seqhdr.ref_frame_mvs != 0 &&
                seqhdr.order_hint != 0 && IS_INTER_OR_SWITCH(hdr)) {
                hdr.use_ref_frame_mvs = dav1d_get_bit(gb);
            }
        }

        if (seqhdr.reduced_still_picture_header == 0 && hdr.disable_cdf_update == 0)
            hdr.refresh_context = dav1d_get_bit(gb) == 0 ? 1 : 0;

        // tile data
        hdr.tiling.uniform = dav1d_get_bit(gb);
        int sbsz_min1 = (64 << seqhdr.sb128) - 1;
        int sbsz_log2 = 6 + seqhdr.sb128;
        int sbw = (hdr.width[0] + sbsz_min1) >> sbsz_log2;
        int sbh = (hdr.height + sbsz_min1) >> sbsz_log2;
        int max_tile_width_sb = 4096 >> sbsz_log2;
        int max_tile_area_sb = (4096 * 2304) >> (2 * sbsz_log2);
        hdr.tiling.min_log2_cols = tile_log2(max_tile_width_sb, sbw);
        hdr.tiling.max_log2_cols = tile_log2(1, imin(sbw, DAV1D_MAX_TILE_COLS));
        hdr.tiling.max_log2_rows = tile_log2(1, imin(sbh, DAV1D_MAX_TILE_ROWS));
        int min_log2_tiles = imax(tile_log2(max_tile_area_sb, sbw * sbh), hdr.tiling.min_log2_cols);
        if (hdr.tiling.uniform != 0) {
            for (hdr.tiling.log2_cols = hdr.tiling.min_log2_cols;
                 hdr.tiling.log2_cols < hdr.tiling.max_log2_cols && dav1d_get_bit(gb) != 0;
                 hdr.tiling.log2_cols++) ;
            int tile_w = 1 + ((sbw - 1) >> hdr.tiling.log2_cols);
            hdr.tiling.cols = 0;
            for (int sbx = 0; sbx < sbw; sbx += tile_w, hdr.tiling.cols++)
                hdr.tiling.col_start_sb[hdr.tiling.cols] = sbx;
            hdr.tiling.min_log2_rows = imax(min_log2_tiles - hdr.tiling.log2_cols, 0);

            for (hdr.tiling.log2_rows = hdr.tiling.min_log2_rows;
                 hdr.tiling.log2_rows < hdr.tiling.max_log2_rows && dav1d_get_bit(gb) != 0;
                 hdr.tiling.log2_rows++) ;
            int tile_h = 1 + ((sbh - 1) >> hdr.tiling.log2_rows);
            hdr.tiling.rows = 0;
            for (int sby = 0; sby < sbh; sby += tile_h, hdr.tiling.rows++)
                hdr.tiling.row_start_sb[hdr.tiling.rows] = sby;
        } else {
            hdr.tiling.cols = 0;
            int widest_tile = 0, area_sb = sbw * sbh;
            for (int sbx = 0; sbx < sbw && hdr.tiling.cols < DAV1D_MAX_TILE_COLS; hdr.tiling.cols++) {
                int tile_width_sb = imin(sbw - sbx, max_tile_width_sb);
                int tile_w = tile_width_sb > 1 ? 1 + dav1d_get_uniform(gb, tile_width_sb) : 1;
                hdr.tiling.col_start_sb[hdr.tiling.cols] = sbx;
                sbx += tile_w;
                widest_tile = imax(widest_tile, tile_w);
            }
            hdr.tiling.log2_cols = tile_log2(1, hdr.tiling.cols);
            if (min_log2_tiles != 0) area_sb >>= min_log2_tiles + 1;
            int max_tile_height_sb = imax(area_sb / widest_tile, 1);

            hdr.tiling.rows = 0;
            for (int sby = 0; sby < sbh && hdr.tiling.rows < DAV1D_MAX_TILE_ROWS; hdr.tiling.rows++) {
                int tile_height_sb = imin(sbh - sby, max_tile_height_sb);
                int tile_h = tile_height_sb > 1 ? 1 + dav1d_get_uniform(gb, tile_height_sb) : 1;
                hdr.tiling.row_start_sb[hdr.tiling.rows] = sby;
                sby += tile_h;
            }
            hdr.tiling.log2_rows = tile_log2(1, hdr.tiling.rows);
        }
        hdr.tiling.col_start_sb[hdr.tiling.cols] = sbw;
        hdr.tiling.row_start_sb[hdr.tiling.rows] = sbh;
        if (hdr.tiling.log2_cols != 0 || hdr.tiling.log2_rows != 0) {
            hdr.tiling.update = dav1d_get_bits(gb, hdr.tiling.log2_cols + hdr.tiling.log2_rows);
            if (hdr.tiling.update >= hdr.tiling.cols * hdr.tiling.rows) return DAV1D_ERR_EINVAL;
            hdr.tiling.n_bytes = dav1d_get_bits(gb, 2) + 1;
        }

        // quant data
        hdr.quant.yac = dav1d_get_bits(gb, 8);
        if (dav1d_get_bit(gb) != 0) hdr.quant.ydc_delta = dav1d_get_sbits(gb, 7);
        if (seqhdr.monochrome == 0) {
            int diff_uv_delta = seqhdr.separate_uv_delta_q != 0 ? dav1d_get_bit(gb) : 0;
            if (dav1d_get_bit(gb) != 0) hdr.quant.udc_delta = dav1d_get_sbits(gb, 7);
            if (dav1d_get_bit(gb) != 0) hdr.quant.uac_delta = dav1d_get_sbits(gb, 7);
            if (diff_uv_delta != 0) {
                if (dav1d_get_bit(gb) != 0) hdr.quant.vdc_delta = dav1d_get_sbits(gb, 7);
                if (dav1d_get_bit(gb) != 0) hdr.quant.vac_delta = dav1d_get_sbits(gb, 7);
            } else {
                hdr.quant.vdc_delta = hdr.quant.udc_delta;
                hdr.quant.vac_delta = hdr.quant.uac_delta;
            }
        }
        hdr.quant.qm = dav1d_get_bit(gb);
        if (hdr.quant.qm != 0) {
            hdr.quant.qm_y = dav1d_get_bits(gb, 4);
            hdr.quant.qm_u = dav1d_get_bits(gb, 4);
            hdr.quant.qm_v = seqhdr.separate_uv_delta_q != 0 ? dav1d_get_bits(gb, 4) : hdr.quant.qm_u;
        }

        // segmentation data
        hdr.segmentation.enabled = dav1d_get_bit(gb);
        if (hdr.segmentation.enabled != 0) {
            if (hdr.primary_ref_frame == DAV1D_PRIMARY_REF_NONE) {
                hdr.segmentation.update_map = 1;
                hdr.segmentation.update_data = 1;
            } else {
                hdr.segmentation.update_map = dav1d_get_bit(gb);
                if (hdr.segmentation.update_map != 0)
                    hdr.segmentation.temporal = dav1d_get_bit(gb);
                hdr.segmentation.update_data = dav1d_get_bit(gb);
            }

            if (hdr.segmentation.update_data != 0) {
                hdr.segmentation.seg_data.last_active_segid = -1;
                for (int i = 0; i < DAV1D_MAX_SEGMENTS; i++) {
                    Dav1dSegmentationData seg = hdr.segmentation.seg_data.d[i];
                    if (dav1d_get_bit(gb) != 0) {
                        seg.delta_q = (short) dav1d_get_sbits(gb, 9);
                        hdr.segmentation.seg_data.last_active_segid = i;
                    }
                    if (dav1d_get_bit(gb) != 0) {
                        seg.delta_lf_y_v = (byte) dav1d_get_sbits(gb, 7);
                        hdr.segmentation.seg_data.last_active_segid = i;
                    }
                    if (dav1d_get_bit(gb) != 0) {
                        seg.delta_lf_y_h = (byte) dav1d_get_sbits(gb, 7);
                        hdr.segmentation.seg_data.last_active_segid = i;
                    }
                    if (dav1d_get_bit(gb) != 0) {
                        seg.delta_lf_u = (byte) dav1d_get_sbits(gb, 7);
                        hdr.segmentation.seg_data.last_active_segid = i;
                    }
                    if (dav1d_get_bit(gb) != 0) {
                        seg.delta_lf_v = (byte) dav1d_get_sbits(gb, 7);
                        hdr.segmentation.seg_data.last_active_segid = i;
                    }
                    if (dav1d_get_bit(gb) != 0) {
                        seg.ref = (byte) dav1d_get_bits(gb, 3);
                        hdr.segmentation.seg_data.last_active_segid = i;
                        hdr.segmentation.seg_data.preskip = 1;
                    } else {
                        seg.ref = -1;
                    }
                    if ((seg.skip = dav1d_get_bit(gb)) != 0) {
                        hdr.segmentation.seg_data.last_active_segid = i;
                        hdr.segmentation.seg_data.preskip = 1;
                    }
                    if ((seg.globalmv = dav1d_get_bit(gb)) != 0) {
                        hdr.segmentation.seg_data.last_active_segid = i;
                        hdr.segmentation.seg_data.preskip = 1;
                    }
                }
            } else {
                int pri_ref = hdr.refidx[hdr.primary_ref_frame];
                if (c.refs[pri_ref].p.p.frame_hdr == null) return DAV1D_ERR_EINVAL;
                hdr.segmentation.seg_data.copyFrom(c.refs[pri_ref].p.p.frame_hdr.segmentation.seg_data);
            }
        } else {
            for (int i = 0; i < DAV1D_MAX_SEGMENTS; i++)
                hdr.segmentation.seg_data.d[i].ref = -1;
        }

        // delta q
        if (hdr.quant.yac != 0) {
            hdr.delta.q_present = dav1d_get_bit(gb);
            if (hdr.delta.q_present != 0) {
                hdr.delta.q_res_log2 = dav1d_get_bits(gb, 2);
                if (hdr.allow_intrabc == 0) {
                    hdr.delta.lf_present = dav1d_get_bit(gb);
                    if (hdr.delta.lf_present != 0) {
                        hdr.delta.lf_res_log2 = dav1d_get_bits(gb, 2);
                        hdr.delta.lf_multi = dav1d_get_bit(gb);
                    }
                }
            }
        }

        // derive lossless flags
        boolean delta_lossless = hdr.quant.ydc_delta == 0 && hdr.quant.udc_delta == 0 &&
                hdr.quant.uac_delta == 0 && hdr.quant.vdc_delta == 0 && hdr.quant.vac_delta == 0;
        hdr.all_lossless = 1;
        for (int i = 0; i < DAV1D_MAX_SEGMENTS; i++) {
            hdr.segmentation.qidx[i] = hdr.segmentation.enabled != 0
                    ? iclip_u8(hdr.quant.yac + hdr.segmentation.seg_data.d[i].delta_q)
                    : hdr.quant.yac;
            hdr.segmentation.lossless[i] = (hdr.segmentation.qidx[i] == 0 && delta_lossless) ? 1 : 0;
            hdr.all_lossless &= hdr.segmentation.lossless[i];
        }

        // loopfilter
        if (hdr.all_lossless != 0 || hdr.allow_intrabc != 0) {
            hdr.loopfilter.mode_ref_delta_enabled = 1;
            hdr.loopfilter.mode_ref_delta_update = 1;
            hdr.loopfilter.mode_ref_deltas.copyFrom(DEFAULT_MODE_REF_DELTAS);
        } else {
            hdr.loopfilter.level_y[0] = dav1d_get_bits(gb, 6);
            hdr.loopfilter.level_y[1] = dav1d_get_bits(gb, 6);
            if (seqhdr.monochrome == 0 && (hdr.loopfilter.level_y[0] != 0 || hdr.loopfilter.level_y[1] != 0)) {
                hdr.loopfilter.level_u = dav1d_get_bits(gb, 6);
                hdr.loopfilter.level_v = dav1d_get_bits(gb, 6);
            }
            hdr.loopfilter.sharpness = dav1d_get_bits(gb, 3);
            if (hdr.primary_ref_frame == DAV1D_PRIMARY_REF_NONE) {
                hdr.loopfilter.mode_ref_deltas.copyFrom(DEFAULT_MODE_REF_DELTAS);
            } else {
                int ref = hdr.refidx[hdr.primary_ref_frame];
                if (c.refs[ref].p.p.frame_hdr == null) return DAV1D_ERR_EINVAL;
                hdr.loopfilter.mode_ref_deltas.copyFrom(c.refs[ref].p.p.frame_hdr.loopfilter.mode_ref_deltas);
            }
            hdr.loopfilter.mode_ref_delta_enabled = dav1d_get_bit(gb);
            if (hdr.loopfilter.mode_ref_delta_enabled != 0) {
                hdr.loopfilter.mode_ref_delta_update = dav1d_get_bit(gb);
                if (hdr.loopfilter.mode_ref_delta_update != 0) {
                    for (int i = 0; i < 8; i++)
                        if (dav1d_get_bit(gb) != 0)
                            hdr.loopfilter.mode_ref_deltas.ref_delta[i] = (byte) dav1d_get_sbits(gb, 7);
                    for (int i = 0; i < 2; i++)
                        if (dav1d_get_bit(gb) != 0)
                            hdr.loopfilter.mode_ref_deltas.mode_delta[i] = (byte) dav1d_get_sbits(gb, 7);
                }
            }
        }

        // cdef
        if (hdr.all_lossless == 0 && seqhdr.cdef != 0 && hdr.allow_intrabc == 0) {
            hdr.cdef.damping = dav1d_get_bits(gb, 2) + 3;
            hdr.cdef.n_bits = dav1d_get_bits(gb, 2);
            for (int i = 0; i < (1 << hdr.cdef.n_bits); i++) {
                hdr.cdef.y_strength[i] = dav1d_get_bits(gb, 6);
                if (seqhdr.monochrome == 0)
                    hdr.cdef.uv_strength[i] = dav1d_get_bits(gb, 6);
            }
        }

        // restoration
        if ((hdr.all_lossless == 0 || hdr.width[0] != hdr.width[1]) &&
            seqhdr.restoration != 0 && hdr.allow_intrabc == 0) {
            hdr.restoration.type[0] = dav1d_get_bits(gb, 2);
            if (seqhdr.monochrome == 0) {
                hdr.restoration.type[1] = dav1d_get_bits(gb, 2);
                hdr.restoration.type[2] = dav1d_get_bits(gb, 2);
            }
            if (hdr.restoration.type[0] != 0 || hdr.restoration.type[1] != 0 || hdr.restoration.type[2] != 0) {
                hdr.restoration.unit_size[0] = 6 + seqhdr.sb128;
                if (dav1d_get_bit(gb) != 0) {
                    hdr.restoration.unit_size[0]++;
                    if (seqhdr.sb128 == 0)
                        hdr.restoration.unit_size[0] += dav1d_get_bit(gb);
                }
                hdr.restoration.unit_size[1] = hdr.restoration.unit_size[0];
                if ((hdr.restoration.type[1] != 0 || hdr.restoration.type[2] != 0) &&
                    seqhdr.ss_hor == 1 && seqhdr.ss_ver == 1) {
                    hdr.restoration.unit_size[1] -= dav1d_get_bit(gb);
                }
            } else {
                hdr.restoration.unit_size[0] = 8;
            }
        }

        if (hdr.all_lossless == 0)
            hdr.txfm_mode = dav1d_get_bit(gb) != 0 ? DAV1D_TX_SWITCHABLE : DAV1D_TX_LARGEST;

        if (IS_INTER_OR_SWITCH(hdr))
            hdr.switchable_comp_refs = dav1d_get_bit(gb);

        if (hdr.switchable_comp_refs != 0 && IS_INTER_OR_SWITCH(hdr) && seqhdr.order_hint != 0) {
            int poc = hdr.frame_offset;
            int off_before = -1, off_after = -1;
            int off_before_idx = 0, off_after_idx = 0;
            for (int i = 0; i < 7; i++) {
                if (c.refs[hdr.refidx[i]].p.p.frame_hdr == null) return DAV1D_ERR_EINVAL;
                int refpoc = c.refs[hdr.refidx[i]].p.p.frame_hdr.frame_offset;
                int diff = Dav1dEnv.get_poc_diff(seqhdr.order_hint_n_bits, refpoc, poc);
                if (diff > 0) {
                    if (off_after < 0 || Dav1dEnv.get_poc_diff(seqhdr.order_hint_n_bits, off_after, refpoc) > 0) {
                        off_after = refpoc;
                        off_after_idx = i;
                    }
                } else if (diff < 0 && (off_before < 0 || Dav1dEnv.get_poc_diff(seqhdr.order_hint_n_bits, refpoc, off_before) > 0)) {
                    off_before = refpoc;
                    off_before_idx = i;
                }
            }
            if ((off_before | off_after) >= 0) {
                hdr.skip_mode_refs[0] = imin(off_before_idx, off_after_idx);
                hdr.skip_mode_refs[1] = imax(off_before_idx, off_after_idx);
                hdr.skip_mode_allowed = 1;
            } else if (off_before >= 0) {
                int off_before2 = -1, off_before2_idx = 0;
                for (int i = 0; i < 7; i++) {
                    if (c.refs[hdr.refidx[i]].p.p.frame_hdr == null) return DAV1D_ERR_EINVAL;
                    int refpoc = c.refs[hdr.refidx[i]].p.p.frame_hdr.frame_offset;
                    if (Dav1dEnv.get_poc_diff(seqhdr.order_hint_n_bits, refpoc, off_before) < 0) {
                        if (off_before2 < 0 || Dav1dEnv.get_poc_diff(seqhdr.order_hint_n_bits, refpoc, off_before2) > 0) {
                            off_before2 = refpoc;
                            off_before2_idx = i;
                        }
                    }
                }
                if (off_before2 >= 0) {
                    hdr.skip_mode_refs[0] = imin(off_before_idx, off_before2_idx);
                    hdr.skip_mode_refs[1] = imax(off_before_idx, off_before2_idx);
                    hdr.skip_mode_allowed = 1;
                }
            }
        }
        if (hdr.skip_mode_allowed != 0)
            hdr.skip_mode_enabled = dav1d_get_bit(gb);
        if (hdr.error_resilient_mode == 0 && IS_INTER_OR_SWITCH(hdr) && seqhdr.warped_motion != 0)
            hdr.warp_motion = dav1d_get_bit(gb);
        hdr.reduced_txtp_set = dav1d_get_bit(gb);

        for (int i = 0; i < 7; i++)
            hdr.gmv[i].copyFrom(Dav1dTables.dav1d_default_wm_params);

        if (IS_INTER_OR_SWITCH(hdr)) {
            for (int i = 0; i < 7; i++) {
                hdr.gmv[i].type = dav1d_get_bit(gb) == 0 ? DAV1D_WM_TYPE_IDENTITY
                        : dav1d_get_bit(gb) != 0 ? DAV1D_WM_TYPE_ROT_ZOOM
                        : dav1d_get_bit(gb) != 0 ? DAV1D_WM_TYPE_TRANSLATION
                        : DAV1D_WM_TYPE_AFFINE;

                if (hdr.gmv[i].type == DAV1D_WM_TYPE_IDENTITY) continue;

                Dav1dWarpedMotionParams ref_gmv;
                if (hdr.primary_ref_frame == DAV1D_PRIMARY_REF_NONE) {
                    ref_gmv = Dav1dTables.dav1d_default_wm_params;
                } else {
                    int pri_ref = hdr.refidx[hdr.primary_ref_frame];
                    if (c.refs[pri_ref].p.p.frame_hdr == null) return DAV1D_ERR_EINVAL;
                    ref_gmv = c.refs[pri_ref].p.p.frame_hdr.gmv[i];
                }
                int[] mat = hdr.gmv[i].matrix;
                int[] ref_mat = ref_gmv.matrix;
                int bits, shift;
                if (hdr.gmv[i].type >= DAV1D_WM_TYPE_ROT_ZOOM) {
                    mat[2] = (1 << 16) + 2 * dav1d_get_bits_subexp(gb, (ref_mat[2] - (1 << 16)) >> 1, 12);
                    mat[3] = 2 * dav1d_get_bits_subexp(gb, ref_mat[3] >> 1, 12);
                    bits = 12;
                    shift = 10;
                } else {
                    int hp0 = hdr.hp == 0 ? 1 : 0;
                    bits = 9 - hp0;
                    shift = 13 + hp0;
                }
                if (hdr.gmv[i].type == DAV1D_WM_TYPE_AFFINE) {
                    mat[4] = 2 * dav1d_get_bits_subexp(gb, ref_mat[4] >> 1, 12);
                    mat[5] = (1 << 16) + 2 * dav1d_get_bits_subexp(gb, (ref_mat[5] - (1 << 16)) >> 1, 12);
                } else {
                    mat[4] = -mat[3];
                    mat[5] = mat[2];
                }
                mat[0] = dav1d_get_bits_subexp(gb, ref_mat[0] >> shift, bits) * (1 << shift);
                mat[1] = dav1d_get_bits_subexp(gb, ref_mat[1] >> shift, bits) * (1 << shift);
            }
        }

        // film grain
        if (seqhdr.film_grain_present != 0 && (hdr.show_frame != 0 || hdr.showable_frame != 0)) {
            hdr.film_grain.present = dav1d_get_bit(gb);
            if (hdr.film_grain.present != 0) {
                int seed = dav1d_get_bits(gb, 16);
                hdr.film_grain.update = (hdr.frame_type != DAV1D_FRAME_TYPE_INTER || dav1d_get_bit(gb) != 0) ? 1 : 0;
                if (hdr.film_grain.update == 0) {
                    int refidx = dav1d_get_bits(gb, 3);
                    int i;
                    for (i = 0; i < 7; i++) if (hdr.refidx[i] == refidx) break;
                    if (i == 7 || c.refs[refidx].p.p.frame_hdr == null) return DAV1D_ERR_EINVAL;
                    hdr.film_grain.data.copyFrom(c.refs[refidx].p.p.frame_hdr.film_grain.data);
                    hdr.film_grain.data.seed = seed;
                } else {
                    Dav1dFilmGrainData fgd = hdr.film_grain.data;
                    fgd.seed = seed;
                    fgd.num_y_points = dav1d_get_bits(gb, 4);
                    if (fgd.num_y_points > 14) return DAV1D_ERR_EINVAL;
                    for (int i = 0; i < fgd.num_y_points; i++) {
                        fgd.y_points[i][0] = dav1d_get_bits(gb, 8);
                        if (i > 0 && fgd.y_points[i - 1][0] >= fgd.y_points[i][0]) return DAV1D_ERR_EINVAL;
                        fgd.y_points[i][1] = dav1d_get_bits(gb, 8);
                    }
                    if (seqhdr.monochrome == 0)
                        fgd.chroma_scaling_from_luma = dav1d_get_bit(gb);
                    if (seqhdr.monochrome != 0 || fgd.chroma_scaling_from_luma != 0 ||
                        (seqhdr.ss_ver == 1 && seqhdr.ss_hor == 1 && fgd.num_y_points == 0)) {
                        fgd.num_uv_points[0] = fgd.num_uv_points[1] = 0;
                    } else {
                        for (int pl = 0; pl < 2; pl++) {
                            fgd.num_uv_points[pl] = dav1d_get_bits(gb, 4);
                            if (fgd.num_uv_points[pl] > 10) return DAV1D_ERR_EINVAL;
                            for (int i = 0; i < fgd.num_uv_points[pl]; i++) {
                                fgd.uv_points[pl][i][0] = dav1d_get_bits(gb, 8);
                                if (i > 0 && fgd.uv_points[pl][i - 1][0] >= fgd.uv_points[pl][i][0])
                                    return DAV1D_ERR_EINVAL;
                                fgd.uv_points[pl][i][1] = dav1d_get_bits(gb, 8);
                            }
                        }
                    }
                    if (seqhdr.ss_hor == 1 && seqhdr.ss_ver == 1 &&
                        (fgd.num_uv_points[0] != 0) != (fgd.num_uv_points[1] != 0))
                        return DAV1D_ERR_EINVAL;

                    fgd.scaling_shift = dav1d_get_bits(gb, 2) + 8;
                    fgd.ar_coeff_lag = dav1d_get_bits(gb, 2);
                    int num_y_pos = 2 * fgd.ar_coeff_lag * (fgd.ar_coeff_lag + 1);
                    if (fgd.num_y_points != 0) {
                        for (int i = 0; i < num_y_pos; i++)
                            fgd.ar_coeffs_y[i] = (byte) (dav1d_get_bits(gb, 8) - 128);
                    }
                    for (int pl = 0; pl < 2; pl++) {
                        if (fgd.num_uv_points[pl] != 0 || fgd.chroma_scaling_from_luma != 0) {
                            int num_uv_pos = num_y_pos + (fgd.num_y_points != 0 ? 1 : 0);
                            for (int i = 0; i < num_uv_pos; i++)
                                fgd.ar_coeffs_uv[pl][i] = (byte) (dav1d_get_bits(gb, 8) - 128);
                            if (fgd.num_y_points == 0)
                                fgd.ar_coeffs_uv[pl][num_uv_pos] = 0;
                        }
                    }
                    fgd.ar_coeff_shift = dav1d_get_bits(gb, 2) + 6;
                    fgd.grain_scale_shift = dav1d_get_bits(gb, 2);
                    for (int pl = 0; pl < 2; pl++) {
                        if (fgd.num_uv_points[pl] != 0) {
                            fgd.uv_mult[pl] = dav1d_get_bits(gb, 8) - 128;
                            fgd.uv_luma_mult[pl] = dav1d_get_bits(gb, 8) - 128;
                            fgd.uv_offset[pl] = dav1d_get_bits(gb, 9) - 256;
                        }
                    }
                    fgd.overlap_flag = dav1d_get_bit(gb);
                    fgd.clip_to_restricted_range = dav1d_get_bit(gb);
                }
            }
        }

        return 0;
    }

    private static void parse_tile_hdr(Dav1dContext c, GetBits gb) {
        int n_tiles = c.frame_hdr.tiling.cols * c.frame_hdr.tiling.rows;
        int have_tile_pos = n_tiles > 1 ? dav1d_get_bit(gb) : 0;
        if (have_tile_pos != 0) {
            int n_bits = c.frame_hdr.tiling.log2_cols + c.frame_hdr.tiling.log2_rows;
            c.tile[c.n_tile_data].start = dav1d_get_bits(gb, n_bits);
            c.tile[c.n_tile_data].end = dav1d_get_bits(gb, n_bits);
        } else {
            c.tile[c.n_tile_data].start = 0;
            c.tile[c.n_tile_data].end = n_tiles - 1;
        }
    }

    /** Discards the frame that is currently being received. */
    static void dav1d_reset_frame(Dav1dContext c) {
        for (int n = 0; n < c.n_tile_data; n++)
            c.tile[n].data.unref();
        c.n_tile_data = 0;
        c.n_tiles = 0;
        c.frame_hdr = null;
    }

    /** Reports a frame whose tile groups didn't cover all of its tiles. */
    private static void incomplete_frame(Dav1dContext c) {
        c.cached_error = DAV1D_ERR_EINVAL;
        c.cached_error_props.copyFrom(c.n_tile_data != 0 ? c.tile[0].data.m : c.frame_hdr_props);
        dav1d_reset_frame(c);
    }

    private static void update_temporal_unit(Dav1dContext c, long timestamp) {
        int spatial_id = c.frame_hdr.spatial_id;

        // A temporal unit contains frames in increasing order of spatial_id,
        // with the shown frame being the last frame of each layer, and all of
        // them have the same timestamp. Use that to detect new temporal units
        // in the absence of temporal delimiters.
        if (spatial_id < c.tu_spatial_id ||
            (!c.tu_delimiter && timestamp != Long.MIN_VALUE && timestamp != c.tu_timestamp)) {
            c.temporal_unit++;
            c.tu_timestamp = timestamp;
            c.tu_delimiter = false;
        }
        c.tu_spatial_id = spatial_id +
                (c.frame_hdr.show_frame != 0 || c.frame_hdr.show_existing_frame != 0 ? 1 : 0);
    }

    private static void show_existing_frame(Dav1dContext c, Dav1dThreadPicture out, Dav1dDataProps props) {
        out.copyFrom(c.refs[c.frame_hdr.existing_frame_idx].p);
        out.visible = true;
        out.highest_layer = c.frame_hdr.spatial_id >= c.max_spatial_id;
        out.temporal_unit = c.temporal_unit;

        // The operating parameters info may have changed since the frame was decoded.
        out.p.seq_hdr = c.seq_hdr;

        out.p.m.copyFrom(props);
        out.p.content_light = c.content_light;
        out.p.mastering_display = c.mastering_display;
        out.p.itut_t35 = c.itut_t35;
        out.p.n_itut_t35 = c.n_itut_t35;
        // Must be removed from the context after being attached to the frame
        c.itut_t35 = null;
        c.n_itut_t35 = 0;
    }

    public static int dav1d_parse_obus(Dav1dContext c, Dav1dData in, FrameSubmitter submitter) {
        int res = parse_obus(c, in, submitter);
        // also discard the pending frame on errors, so that it isn't reported as incomplete on top
        if (res < 0) dav1d_reset_frame(c);
        return res;
    }

    private static int parse_obus(Dav1dContext c, Dav1dData in, FrameSubmitter submitter) {
        GetBits gb = new GetBits();
        dav1d_init_get_bits(gb, in.data, in.offset, in.sz);

        int obu_forbidden_bit = dav1d_get_bit(gb);
        if (c.strict_std_compliance != 0 && obu_forbidden_bit != 0) return DAV1D_ERR_EINVAL;
        int type = dav1d_get_bits(gb, 4);
        int has_extension = dav1d_get_bit(gb);
        int has_length_field = dav1d_get_bit(gb);
        dav1d_get_bit(gb); // reserved

        int temporal_id = 0, spatial_id = 0;
        if (has_extension != 0) {
            temporal_id = dav1d_get_bits(gb, 3);
            spatial_id = dav1d_get_bits(gb, 2);
            dav1d_get_bits(gb, 3);
        }

        if (has_length_field != 0) {
            int len = dav1d_get_uleb128(gb);
            if (Integer.compareUnsigned(len, gb.ptr_end - gb.ptr) > 0) return DAV1D_ERR_EINVAL;
            gb.ptr_end = gb.ptr + len;
        }
        if (gb.error != 0) return DAV1D_ERR_EINVAL;

        if (type != DAV1D_OBU_SEQ_HDR && type != DAV1D_OBU_TD &&
            has_extension != 0 && c.operating_point_idc != 0) {
            int in_temporal_layer = (c.operating_point_idc >> temporal_id) & 1;
            int in_spatial_layer = (c.operating_point_idc >> (spatial_id + 8)) & 1;
            if (in_temporal_layer == 0 || in_spatial_layer == 0)
                return gb.ptr_end - gb.ptr_start;
        }

        boolean parseTileGrp = false;
        switch (type) {
            case DAV1D_OBU_SEQ_HDR: {
                Dav1dSequenceHeader seq_hdr = new Dav1dSequenceHeader();
                if (parse_seq_hdr(seq_hdr, gb, c.strict_std_compliance) < 0)
                    return DAV1D_ERR_EINVAL;

                // keep using the existing one if they are identical
                boolean same_seq = seq_hdr.equalsNonOperatingParamInfo(c.seq_hdr);
                if (same_seq && seq_hdr.equalsOperatingParamInfo(c.seq_hdr)) break;

                int op_idx = c.operating_point < seq_hdr.num_operating_points ? c.operating_point : 0;
                c.operating_point_idc = seq_hdr.operating_points[op_idx].idc;
                int spatial_mask = c.operating_point_idc >>> 8;
                c.max_spatial_id = spatial_mask != 0 ? ulog2(spatial_mask) : 0;

                // operating_parameter_info is allowed to change in sequence headers
                // of a single sequence, see 7.5
                if (c.seq_hdr != null && !same_seq) {
                    if (c.frame_hdr != null) incomplete_frame(c);
                    c.mastering_display = null;
                    c.content_light = null;
                    for (int i = 0; i < 8; i++) {
                        c.refs[i].p.unref();
                        c.refs[i].segmap = null;
                        c.refs[i].refmvs = null;
                        Dav1dCdf.dav1d_cdf_thread_unref(c.cdf[i]);
                    }
                    c.temporal_unit++;
                }
                c.seq_hdr = seq_hdr;
                break;
            }
            case DAV1D_OBU_REDUNDANT_FRAME_HDR:
                if (c.frame_hdr != null) break;
                // fall-through
            case DAV1D_OBU_FRAME:
            case DAV1D_OBU_FRAME_HDR: {
                if (c.seq_hdr == null) return DAV1D_ERR_EINVAL;
                if (c.frame_hdr != null) {
                    incomplete_frame(c);
                    return 0; // parse this OBU after the error has been returned
                }
                c.frame_hdr = new Dav1dFrameHeader();
                c.frame_hdr.temporal_id = temporal_id;
                c.frame_hdr.spatial_id = spatial_id;
                if (parse_frame_hdr(c, gb) < 0) return DAV1D_ERR_EINVAL;
                if (type != DAV1D_OBU_FRAME) {
                    if (check_trailing_bits(gb, c.strict_std_compliance) < 0) return DAV1D_ERR_EINVAL;
                }
                update_temporal_unit(c, in.m.timestamp);
                if (c.frame_size_limit != 0 && (long) c.frame_hdr.width[1] * c.frame_hdr.height > (c.frame_size_limit & 0xFFFF_FFFFL)) {
                    return DAV1D_ERR_EINVAL;
                }
                if (c.frame_hdr.show_existing_frame == 0) c.frame_hdr_props.copyFrom(in.m);
                if (type != DAV1D_OBU_FRAME) break;
                // OBU_FRAMEs shouldn't be signaled with show_existing_frame
                if (c.frame_hdr.show_existing_frame != 0) return DAV1D_ERR_EINVAL;
                dav1d_bytealign_get_bits(gb);
                parseTileGrp = true;
                break;
            }
            case DAV1D_OBU_TILE_GRP:
                parseTileGrp = true;
                break;
            case DAV1D_OBU_METADATA: {
                int meta_type = dav1d_get_uleb128(gb);
                if (gb.error != 0) return DAV1D_ERR_EINVAL;
                if (meta_type == OBU_META_HDR_CLL) {
                    Dav1dContentLightLevel cll = new Dav1dContentLightLevel();
                    cll.max_content_light_level = dav1d_get_bits(gb, 16);
                    cll.max_frame_average_light_level = dav1d_get_bits(gb, 16);
                    if (check_trailing_bits(gb, c.strict_std_compliance) < 0) return DAV1D_ERR_EINVAL;
                    c.content_light = cll;
                } else if (meta_type == OBU_META_HDR_MDCV) {
                    Dav1dMasteringDisplay mdcv = new Dav1dMasteringDisplay();
                    for (int i = 0; i < 3; i++) {
                        mdcv.primaries[i][0] = dav1d_get_bits(gb, 16);
                        mdcv.primaries[i][1] = dav1d_get_bits(gb, 16);
                    }
                    mdcv.white_point[0] = dav1d_get_bits(gb, 16);
                    mdcv.white_point[1] = dav1d_get_bits(gb, 16);
                    mdcv.max_luminance = dav1d_get_bits(gb, 32);
                    mdcv.min_luminance = dav1d_get_bits(gb, 32);
                    if (check_trailing_bits(gb, c.strict_std_compliance) < 0) return DAV1D_ERR_EINVAL;
                    c.mastering_display = mdcv;
                }
                break;
            }
            case DAV1D_OBU_TD:
                c.temporal_unit++;
                c.tu_spatial_id = 0;
                c.tu_delimiter = true;
                break;
            case DAV1D_OBU_PADDING:
            default:
                break;
        }

        if (parseTileGrp) {
            if (c.frame_hdr == null) return DAV1D_ERR_EINVAL;
            if (c.n_tile_data_alloc < c.n_tile_data + 1) {
                Dav1dTileGroup[] nt = Arrays.copyOf(c.tile, c.n_tile_data + 1);
                nt[c.n_tile_data] = new Dav1dTileGroup();
                c.tile = nt;
                c.n_tile_data_alloc = c.n_tile_data + 1;
            }
            parse_tile_hdr(c, gb);
            dav1d_bytealign_get_bits(gb);
            if (gb.error != 0) return DAV1D_ERR_EINVAL;

            Dav1dTileGroup tg = c.tile[c.n_tile_data];
            // ensure tile groups are in order and sane, see 6.10.1
            if (tg.start > tg.end || tg.start != c.n_tiles ||
                tg.end >= c.frame_hdr.tiling.cols * c.frame_hdr.tiling.rows) {
                return DAV1D_ERR_EINVAL;
            }
            tg.data.wrap(in.data, gb.ptr, gb.ptr_end - gb.ptr);
            tg.data.m.copyFrom(in.m);
            c.n_tiles += 1 + tg.end - tg.start;
            c.n_tile_data++;
        }

        if (c.frame_hdr != null) {
            if (c.frame_hdr.show_existing_frame != 0) {
                Dav1dContext.RefSlot slot = c.refs[c.frame_hdr.existing_frame_idx];
                if (slot.p.p.frame_hdr == null || slot.p.p.data[0] == null) return DAV1D_ERR_EINVAL;
                show_existing_frame(c, c.out, in.m);
                if (slot.p.p.frame_hdr.frame_type == DAV1D_FRAME_TYPE_KEY) {
                    int r = c.frame_hdr.existing_frame_idx;
                    c.refs[r].p.showable = false;
                    for (int i = 0; i < 8; i++) {
                        if (i == r) continue;
                        c.refs[i].p.copyFrom(c.refs[r].p);
                        Dav1dCdf.dav1d_cdf_thread_ref(c.cdf[i], c.cdf[r]);
                        c.refs[i].segmap = c.refs[r].segmap;
                        c.refs[i].refmvs = null;
                    }
                }
                c.frame_hdr = null;
            } else if (c.n_tiles == c.frame_hdr.tiling.cols * c.frame_hdr.tiling.rows) {
                int res = submitter.submitFrame(c);
                dav1d_reset_frame(c);
                if (res < 0) return res;
            }
        }

        return gb.ptr_end - gb.ptr_start;
    }
}
