/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * HTJ2K (High-Throughput JPEG 2000, ITU-T T.814 | ISO/IEC 15444-15) code-block decoder.
 * A Java port of the generic 32-bit block decoder of OpenJPH (https://github.com/aous72/OpenJPH),
 * which is distributed under the BSD 2-Clause License:
 *
 *   Copyright (c) 2019, Aous Naman
 *   Copyright (c) 2019, Kakadu Software Pty Ltd, Australia
 *   Copyright (c) 2019, The University of New South Wales, Sydney, Australia
 *   All rights reserved.
 *
 *   Redistribution and use in source and binary forms, with or without modification, are permitted
 *   provided that the following conditions are met:
 *   1. Redistributions of source code must retain the above copyright notice, this list of conditions
 *      and the following disclaimer.
 *   2. Redistributions in binary form must reproduce the above copyright notice, this list of
 *      conditions and the following disclaimer in the documentation and/or other materials provided
 *      with the distribution.
 *   THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR
 *   IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND
 *   FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR
 *   CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 *   DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
 *   DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER
 *   IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT
 *   OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package ucar.jpeg.jj2000.j2k.entropy.decoder;

/**
 * Decodes one HT code-block (cleanup pass, and the optional significance-propagation and magnitude-refinement
 * passes) into JJ2000's sign-magnitude layout: sign in bit 31, the magnitude aligned so that bit-plane
 * 30 - missingMsbs is the most significant one coded, with the bin centre set below the last decoded plane
 * (exactly what JJ2000's MQ decoder produces, so the dequantiser and wavelet stages are shared).
 */
public final class HtBlock {
    private HtBlock() { }

    // VLC code tables of T.814 (from OpenJPH's table0.h / table1.h): c_q<<24 | rho<<20 | u_off<<19 | e_k<<15 | e_1<<11 | cwd<<4 | len
    private static final int[] SRC0 = {
        0x0100064, 0x0188BF7, 0x0200003, 0x02917F7, 0x0300115, 0x03915F7, 0x03989F7, 0x0400023,
        0x04A2136, 0x05000E5, 0x05A2236, 0x05A88F7, 0x0600036, 0x06806F7, 0x07002F7, 0x07914F7,
        0x07900D6, 0x0800043, 0x08C43D6, 0x09001D6, 0x09802D6, 0x0A00015, 0x0AC4356, 0x0AD1777,
        0x0B00377, 0x0B88D77, 0x0B88096, 0x0C001E5, 0x0CE6177, 0x0CE2156, 0x0CE4256, 0x0D00677,
        0x0D88A77, 0x0DAA477, 0x0DEC077, 0x0E007B7, 0x0E914B7, 0x0ED4056, 0x0EF23B7, 0x0F005B7,
        0x0FCC9B7, 0x0FDD6B7, 0x0FFE2B7, 0x0FFC396, 0x0FF3737, 0x0FF1196, 0x0FFA8B7, 0x0FFA296,
        0x0FF8B37, 0x1000002, 0x11000E4, 0x11889F7, 0x1200064, 0x12913B6, 0x13001B6, 0x13803D6,
        0x14000A4, 0x14A22B6, 0x15000B6, 0x15A2336, 0x15A8FF7, 0x1600136, 0x1680236, 0x17003F7,
        0x17915F7, 0x1790036, 0x1800024, 0x18C41D6, 0x19002D6, 0x19800D6, 0x1A00356, 0x1AC4156,
        0x1AD16F7, 0x1B002F7, 0x1B88CF7, 0x1B88116, 0x1C00015, 0x1CC4256, 0x1CE2056, 0x1D000F7,
        0x1D88977, 0x1DAA396, 0x1DEC777, 0x1E00377, 0x1E91577, 0x1ED4196, 0x1EF2677, 0x1F00077,
        0x1FDC296, 0x1FC4277, 0x1FD1096, 0x1FF2316, 0x1FF8C77, 0x2000002, 0x21000E4, 0x21889B6,
        0x2200064, 0x22913F7, 0x23002B6, 0x2388B36, 0x23997F7, 0x24000A4, 0x24A20B6, 0x2500015,
        0x25AAAF7, 0x25A8936, 0x25AA236, 0x2600036, 0x26805F7, 0x27001F7, 0x27916F7, 0x2798916,
        0x27BA377, 0x2800024, 0x28C44F7, 0x29003D6, 0x29801D6, 0x2A002D6, 0x2A800D6, 0x2B000F7,
        0x2B91777, 0x2B90356, 0x2C00156, 0x2CA2256, 0x2CE4577, 0x2D00177, 0x2DC4056, 0x2DE2396,
        0x2DE8E77, 0x2E00277, 0x2E917B7, 0x2E90196, 0x2F00477, 0x2FF8A96, 0x2F88896, 0x2F99077,
        0x2FBA316, 0x2FFC3B7, 0x3000003, 0x3100044, 0x3188BD6, 0x32000C5, 0x32914F7, 0x33001D6,
        0x3388856, 0x33997F7, 0x3400165, 0x34A22D6, 0x3500065, 0x35AA9A5, 0x35A88D6, 0x35AA356,
        0x36003F7, 0x36A25F7, 0x36B11F7, 0x37006F7, 0x37B32F7, 0x37B2156, 0x37B9F77, 0x37B8A56,
        0x37B90F7, 0x38000A5, 0x38C4077, 0x3900396, 0x3988B77, 0x39CC577, 0x3A00196, 0x3AC4296,
        0x3AD1177, 0x3B00677, 0x3BD8A77, 0x3B88C77, 0x3B99096, 0x3BDC7B7, 0x3C00316, 0x3CA2116,
        0x3CE43B7, 0x3D005B7, 0x3DCC9B7, 0x3DEAAB7, 0x3DE8A16, 0x3DEE6B7, 0x3DEA016, 0x3DEC4B7,
        0x3E000B7, 0x3EF2737, 0x3EA2137, 0x3EE43E6, 0x3EF1337, 0x3F00537, 0x3FD50E6, 0x3FDCE37,
        0x3FFE037, 0x3FFC125, 0x3FF3237, 0x3FFA9E6, 0x3FFA025, 0x3FF9C37, 0x3FF89C5, 0x3FF92E6,
        0x4000002, 0x41000E4, 0x4188BF7, 0x4200064, 0x42911B6, 0x43002B6, 0x43913D6, 0x4398FF7,
        0x44000A4, 0x44A25F7, 0x45000B6, 0x4580336, 0x4600136, 0x4680236, 0x47001F7, 0x47A26F7,
        0x47A0036, 0x4800024, 0x48C41D6, 0x4900116, 0x4980777, 0x4A00015, 0x4AD52F7, 0x4AD12D6,
        0x4AD40D6, 0x4B004F7, 0x4BD90F7, 0x4B80356, 0x4C00156, 0x4CC4256, 0x4CE2377, 0x4D00577,
        0x4D88877, 0x4D88056, 0x4E00177, 0x4EA2396, 0x4EE4196, 0x4EF1677, 0x4F00277, 0x4FCCC77,
        0x4FC8A96, 0x4FBB7B7, 0x4FB9096, 0x4FDC316, 0x4FFA3B7, 0x5000003, 0x51001A5, 0x5188FF7,
        0x52000A5, 0x52911D6, 0x53002D6, 0x5399DF7, 0x5399396, 0x5398BF7, 0x5400125, 0x54A21F7,
        0x55000D6, 0x55A2356, 0x55A8EF7, 0x5600156, 0x5691256, 0x56B22F7, 0x57004F7, 0x57B3577,
        0x57B2056, 0x57B98F7, 0x57B9777, 0x57B8B77, 0x5800025, 0x58C4196, 0x5900266, 0x59C4177,
        0x59C8E77, 0x5A001C5, 0x5AD5296, 0x5AD1096, 0x5AD4316, 0x5B00277, 0x5BCC877, 0x5BCC116,
        0x5BD9C77, 0x5BD9216, 0x5BD8FB7, 0x5C00016, 0x5CC43E6, 0x5CE23B7, 0x5D005B7, 0x5DCCEB7,
        0x5DCC1E6, 0x5DEA9B7, 0x5DEA2E6, 0x5DE8AB7, 0x5E004B7, 0x5EB30B7, 0x5EF5337, 0x5EF10E6,
        0x5EF6737, 0x5EF4366, 0x5EF2537, 0x5F00137, 0x5FBBC37, 0x5FBB166, 0x5FBAE37, 0x5FFE237,
        0x5FFA0C5, 0x5FEC837, 0x5FFD3D7, 0x5FFC145, 0x5FF9FD7, 0x5FF9045, 0x5FF8866, 0x6000003,
        0x6100044, 0x6188836, 0x62000C5, 0x62910D6, 0x63001A5, 0x6399BD6, 0x63989D6, 0x63992D6,
        0x64000A5, 0x64A23F7, 0x6500356, 0x6588956, 0x65AA7F7, 0x6600256, 0x66915F7, 0x66B21F7,
        0x67006F7, 0x67B34F7, 0x67B2056, 0x67B9AF7, 0x67B8B66, 0x67B9777, 0x6800125, 0x68C40F7,
        0x6900396, 0x6988B77, 0x69CC577, 0x6A00196, 0x6A91296, 0x6AD4177, 0x6B00677, 0x6BCCC77,
        0x6BC8896, 0x6BDD277, 0x6BD9316, 0x6BDC7B7, 0x6C00116, 0x6CE6077, 0x6CE4216, 0x6CE23B7,
        0x6D005B7, 0x6DAAB37, 0x6DAA016, 0x6DE41B7, 0x6DE8EB7, 0x6E002B7, 0x6EF14B7, 0x6E910B7,
        0x6EF6737, 0x6EF43E6, 0x6EF2537, 0x6F00137, 0x6FB31E6, 0x6FF52E6, 0x6FF98E6, 0x6FF9025,
        0x6FDCE37, 0x6FFE166, 0x6FFC066, 0x6FFAA37, 0x6FF89C5, 0x6FFA266, 0x7000125, 0x7100056,
        0x7188FF7, 0x7200396, 0x72913F7, 0x73005F7, 0x73999F7, 0x73996F7, 0x7398AF7, 0x74004F7,
        0x74A20F7, 0x7500577, 0x7588996, 0x75AA777, 0x7600377, 0x7680296, 0x7700177, 0x77B3677,
        0x77B9A77, 0x77B9477, 0x77BA9B7, 0x77B8896, 0x77BA077, 0x78007B7, 0x78C43B7, 0x79005B7,
        0x7980316, 0x7A00537, 0x7A91116, 0x7AD46B7, 0x7B002B7, 0x7BCCCB7, 0x7BD98B7, 0x7BD8F37,
        0x7BDD337, 0x7BD9216, 0x7BDC137, 0x7C00637, 0x7CC4237, 0x7CE2437, 0x7D00037, 0x7DCCFD7,
        0x7DEADD7, 0x7DE8816, 0x7DEE3D7, 0x7DEA3E6, 0x7DEC1D7, 0x7E006D7, 0x7EB32D7, 0x7EF50D7,
        0x7EF11E6, 0x7EF64D7, 0x7EF40E6, 0x7EF2757, 0x7F00157, 0x7FFF865, 0x7FFEB57, 0x7FFBD57,
        0x7FFA9A5, 0x7FFDA57, 0x7FF98A5, 0x7FFCAE6, 0x7FF8804, 0x7FFF657, 0x7FFB366, 0x7FFD025,
        0x7FF90C4, 0x7FFE166, 0x7FFC044, 0x7FFA084,    };
    private static final int[] SRC1 = {
        0x0100003, 0x0188A76, 0x0200063, 0x0291176, 0x03000D5, 0x03803B6, 0x0400023, 0x04A2076,
        0x0500155, 0x05802B6, 0x0600015, 0x06807F7, 0x07001F7, 0x07801B6, 0x0800043, 0x08C4055,
        0x0900195, 0x0980136, 0x0A00095, 0x0AC40B6, 0x0AD13F7, 0x0B005F7, 0x0B80336, 0x0C00115,
        0x0CC4236, 0x0CE26F7, 0x0D000F7, 0x0D80036, 0x0E002F7, 0x0EA24F7, 0x0EA03D6, 0x0F00777,
        0x0F88B77, 0x0F881D6, 0x1000001, 0x1100054, 0x1188FF7, 0x1200094, 0x12911F7, 0x13001D5,
        0x1388BF7, 0x13995F7, 0x14000D5, 0x14A2377, 0x1500036, 0x15806F7, 0x16002F7, 0x16804F7,
        0x17000F7, 0x1780777, 0x1800014, 0x18C4177, 0x19000B6, 0x1980577, 0x1A00336, 0x1A80677,
        0x1B00277, 0x1B802B7, 0x1C00136, 0x1C80477, 0x1D00077, 0x1D807B7, 0x1E003B7, 0x1E805B7,
        0x1F001B7, 0x1FA26B7, 0x1FA0236, 0x2000001, 0x2100094, 0x2188FF7, 0x2200014, 0x2291236,
        0x23003D6, 0x23913F7, 0x23989F7, 0x2400155, 0x24A25F7, 0x2500036, 0x25806F7, 0x26002F7,
        0x26804F7, 0x27000F7, 0x2780177, 0x2800055, 0x28C4777, 0x2900377, 0x2980577, 0x2A001D6,
        0x2AD57B7, 0x2AD12D6, 0x2AD4677, 0x2B00277, 0x2BD9477, 0x2B80077, 0x2C000D6, 0x2C803B7,
        0x2D005B7, 0x2D801B7, 0x2E006B7, 0x2EA22B7, 0x2EA04B7, 0x2F000B7, 0x2FA2737, 0x2FA8B37,
        0x2FB9537, 0x2FFC137, 0x3000002, 0x31000A4, 0x31888B6, 0x3200024, 0x3291236, 0x33000E5,
        0x3399FF7, 0x3399336, 0x3398936, 0x3400165, 0x34A23F7, 0x3500036, 0x3588BD6, 0x35AA1F7,
        0x36001D6, 0x36805F7, 0x37002D6, 0x37A22F7, 0x37A89E6, 0x37B96F7, 0x3800065, 0x38C44F7,
        0x39000D6, 0x3980356, 0x3A00156, 0x3A91256, 0x3AD40F7, 0x3B00056, 0x3BC4396, 0x3BD9977,
        0x3BD9196, 0x3BD8F77, 0x3C00296, 0x3C80096, 0x3D00377, 0x3DA2577, 0x3DA0316, 0x3E00677,
        0x3EA2277, 0x3EE4477, 0x3EF16B7, 0x3F00116, 0x3FB3077, 0x3FB9FB7, 0x3FFD3B7, 0x3FF9216,
        0x3FFC016, 0x3FD45B7, 0x3FFA9B7, 0x3FF8BE6, 0x3FFA2B7, 0x4000001, 0x41000D5, 0x4188FF7,
        0x4200155, 0x42913F7, 0x43005F7, 0x43806F7, 0x4400094, 0x44A2236, 0x4500336, 0x45801F7,
        0x4600136, 0x46802F7, 0x47004F7, 0x4780577, 0x4800014, 0x48C40F7, 0x4900777, 0x4980377,
        0x4A001D6, 0x4A80177, 0x4B00677, 0x4B806B7, 0x4C00055, 0x4CE6277, 0x4CE4477, 0x4CE2077,
        0x4D007B7, 0x4D803B7, 0x4E005B7, 0x4E911B7, 0x4E90036, 0x4F002B7, 0x4F88CB7, 0x4F990B7,
        0x4F983D6, 0x5000002, 0x51001E5, 0x5188BB6, 0x52000A5, 0x52913F7, 0x53001B6, 0x53800B6,
        0x5400024, 0x54A22B6, 0x55000E5, 0x55A2336, 0x55A8FF7, 0x5600136, 0x56806F7, 0x5700236,
        0x57915F7, 0x5790156, 0x5800165, 0x58C4036, 0x59003D6, 0x59801F7, 0x5A001D6, 0x5A802D6,
        0x5B000D6, 0x5B88CF7, 0x5B88356, 0x5C00065, 0x5CA2256, 0x5CE42F7, 0x5D00056, 0x5D88F77,
        0x5DAA396, 0x5DEC0F7, 0x5E00196, 0x5E91577, 0x5ED4016, 0x5EF2377, 0x5F001A5, 0x5FCC977,
        0x5FEAE77, 0x5FF9877, 0x5FF8A96, 0x5FBB277, 0x5FFE096, 0x5FFA316, 0x5FFD477, 0x5FFC116,
        0x5FF9216, 0x6000003, 0x6100024, 0x6188836, 0x62000C4, 0x62913D6, 0x63001D6, 0x63910D6,
        0x6398FF7, 0x6400044, 0x64A22D6, 0x65000A5, 0x65A2356, 0x65A8AF7, 0x6600156, 0x66913F7,
        0x66B25F7, 0x6700256, 0x6791296, 0x67989F7, 0x67BA6F7, 0x6800165, 0x68C4056, 0x6900396,
        0x6980196, 0x6A00065, 0x6AD50F7, 0x6AD1096, 0x6AD44F7, 0x6B000E6, 0x6BD9777, 0x6B91377,
        0x6BD4577, 0x6BD8C77, 0x6C001A5, 0x6CE6177, 0x6CE4677, 0x6CE2277, 0x6D00316, 0x6DEA077,
        0x6DA27B7, 0x6DE43B7, 0x6DE8AB7, 0x6E00116, 0x6EF25B7, 0x6EA21B7, 0x6EF56B7, 0x6EF4216,
        0x6EF1337, 0x6F00016, 0x6F99CB7, 0x6FBB0B7, 0x6FFD737, 0x6FF93E6, 0x6FDCD37, 0x6FFE637,
        0x6FFC1E6, 0x6FFA937, 0x6FFA2E6, 0x6FF8A37, 0x7000044, 0x7100336, 0x7188936, 0x7200236,
        0x72917F7, 0x7300036, 0x7388BF7, 0x73996F7, 0x74002D6, 0x74A25F7, 0x7500165, 0x7588BD6,
        0x75AA1F7, 0x76001D6, 0x7680777, 0x7700065, 0x77BA2F7, 0x77A24F7, 0x77B98F7, 0x77B88D6,
        0x77B9577, 0x7800356, 0x78C4377, 0x7900156, 0x7980277, 0x7A00256, 0x7A80296, 0x7B001A5,
        0x7BD8977, 0x7B88E77, 0x7B99056, 0x7BDC7B7, 0x7C00396, 0x7C80196, 0x7D000C5, 0x7DE8C77,
        0x7D88877, 0x7DAA096, 0x7DEC1B7, 0x7E00316, 0x7EF13B7, 0x7E915B7, 0x7ED43E6, 0x7EF20B7,
        0x7F00003, 0x7FFFEB7, 0x7FFBAB7, 0x7FFDCB7, 0x7FF9916, 0x7FBB216, 0x7FFD016, 0x7FF90A5,
        0x7FDC9E6, 0x7FFE0E6, 0x7FFC125, 0x7FFAAE6, 0x7FF8825, 0x7FFA1C5,    };

    static final int[] VLC0 = new int[1024], VLC1 = new int[1024];
    static final int[] UVLC0 = new int[256 + 64], UVLC1 = new int[256];

    static {
        vlcTable(SRC0, VLC0);
        vlcTable(SRC1, VLC1);
        uvlcTables();
    }

    private static void vlcTable(int[] src, int[] dst) {
        for (int i = 0; i < 1024; i++) {
            int cwd = i & 0x7F, cq = i >> 7;
            for (int e : src) {
                int ecq = e >>> 24, len = e & 0xF, ecwd = (e >> 4) & 0x7F;
                if (ecq == cq && ecwd == (cwd & ((1 << len) - 1))) {
                    int rho = (e >> 20) & 0xF, uoff = (e >> 19) & 1, ek = (e >> 15) & 0xF, e1 = (e >> 11) & 0xF;
                    dst[i] = (rho << 4) | (uoff << 3) | (ek << 12) | (e1 << 8) | len;
                }
            }
        }
    }

    private static void uvlcTables() {
        final int[] dec = {
            3 | (5 << 2) | (5 << 5), 1 | (0 << 2) | (1 << 5), 2 | (0 << 2) | (2 << 5), 1 | (0 << 2) | (1 << 5),
            3 | (1 << 2) | (3 << 5), 1 | (0 << 2) | (1 << 5), 2 | (0 << 2) | (2 << 5), 1 | (0 << 2) | (1 << 5)};
        for (int i = 0; i < 256 + 64; i++) {
            int mode = i >> 6, vlc = i & 0x3F;
            if (mode == 0) { UVLC0[i] = 0; }
            else if (mode <= 2) {
                int d = dec[vlc & 7];
                int tp = d & 3, ts = (d >> 2) & 7, u0s = mode == 1 ? ts : 0, u0 = mode == 1 ? d >> 5 : 0, u1 = mode == 1 ? 0 : d >> 5;
                UVLC0[i] = tp | (ts << 3) | (u0s << 7) | (u0 << 10) | (u1 << 13);
            } else if (mode == 3) {
                int d0 = dec[vlc & 7];
                vlc >>= d0 & 3;
                int d1 = dec[vlc & 7];
                int tp, u0s, ts, u0, u1;
                if ((d0 & 3) == 3) { tp = (d0 & 3) + 1; u0s = (d0 >> 2) & 7; ts = u0s; u0 = d0 >> 5; u1 = (vlc & 1) + 1; }
                else { tp = (d0 & 3) + (d1 & 3); u0s = (d0 >> 2) & 7; ts = u0s + ((d1 >> 2) & 7); u0 = d0 >> 5; u1 = d1 >> 5; }
                UVLC0[i] = tp | (ts << 3) | (u0s << 7) | (u0 << 10) | (u1 << 13);
            } else {
                int d0 = dec[vlc & 7];
                vlc >>= d0 & 3;
                int d1 = dec[vlc & 7];
                int tp = (d0 & 3) + (d1 & 3), u0s = (d0 >> 2) & 7, ts = u0s + ((d1 >> 2) & 7), u0 = (d0 >> 5) + 2, u1 = (d1 >> 5) + 2;
                UVLC0[i] = tp | (ts << 3) | (u0s << 7) | (u0 << 10) | (u1 << 13);
            }
        }
        for (int i = 0; i < 256; i++) {
            int mode = i >> 6, vlc = i & 0x3F;
            if (mode == 0) UVLC1[i] = 0;
            else if (mode <= 2) {
                int d = dec[vlc & 7];
                int tp = d & 3, ts = (d >> 2) & 7, u0s = mode == 1 ? ts : 0, u0 = mode == 1 ? d >> 5 : 0, u1 = mode == 1 ? 0 : d >> 5;
                UVLC1[i] = tp | (ts << 3) | (u0s << 7) | (u0 << 10) | (u1 << 13);
            } else {
                int d0 = dec[vlc & 7];
                vlc >>= d0 & 3;
                int d1 = dec[vlc & 7];
                int tp = (d0 & 3) + (d1 & 3), u0s = (d0 >> 2) & 7, ts = u0s + ((d1 >> 2) & 7), u0 = d0 >> 5, u1 = d1 >> 5;
                UVLC1[i] = tp | (ts << 3) | (u0s << 7) | (u0 << 10) | (u1 << 13);
            }
        }
    }

    // ---- bit readers (byte array + index instead of pointers; bytes outside the array read as 0) ----

    private static int at(byte[] b, int i) { return i >= 0 && i < b.length ? b[i] & 0xFF : 0; }

    /** MEL: forward from the end of MagSgn, events decoded ahead into runs. */
    private static final class Mel {
        byte[] b; int pos; long tmp; int bits, size; boolean unstuff; int k, numRuns; long runs;

        Mel(byte[] data, int off, int lcup, int scup) {
            b = data; pos = off + lcup - scup; size = scup - 1;
            int num = 4;
            for (int i = 0; i < num; i++) {
                long d = size > 0 ? at(b, pos) : 0xFF;
                if (size == 1) d |= 0xF;
                if (size-- > 0) pos++;
                int dBits = 8 - (unstuff ? 1 : 0);
                tmp = (tmp << dBits) | d;
                bits += dBits;
                unstuff = (d & 0xFF) == 0xFF;
            }
            tmp <<= (64 - bits);
        }

        void read() {
            if (bits > 32) return;
            int val = 0xFFFFFFFF;
            if (size > 4) {
                val = at(b, pos) | (at(b, pos + 1) << 8) | (at(b, pos + 2) << 16) | (at(b, pos + 3) << 24);
                pos += 4; size -= 4;
            } else if (size > 0) {
                int i = 0;
                while (size > 1) {
                    int v = at(b, pos++);
                    int m = ~(0xFF << i);
                    val = (val & m) | (v << i);
                    --size; i += 8;
                }
                int v = at(b, pos++) | 0xF;
                int m = ~(0xFF << i);
                val = (val & m) | (v << i);
                --size;
            }
            int nb = 32 - (unstuff ? 1 : 0);
            int t = val & 0xFF;
            boolean us = (val & 0xFF) == 0xFF;
            nb -= us ? 1 : 0;
            t = t << (8 - (us ? 1 : 0));
            t |= (val >>> 8) & 0xFF;
            us = ((val >>> 8) & 0xFF) == 0xFF;
            nb -= us ? 1 : 0;
            t = t << (8 - (us ? 1 : 0));
            t |= (val >>> 16) & 0xFF;
            us = ((val >>> 16) & 0xFF) == 0xFF;
            nb -= us ? 1 : 0;
            t = t << (8 - (us ? 1 : 0));
            t |= (val >>> 24) & 0xFF;
            unstuff = ((val >>> 24) & 0xFF) == 0xFF;
            tmp |= (t & 0xFFFFFFFFL) << (64 - nb - bits);
            bits += nb;
        }

        private static final int[] EXP = {0, 0, 0, 1, 1, 1, 2, 2, 2, 3, 3, 4, 5};

        void decode() {
            if (bits < 6) read();
            while (bits >= 6 && numRuns < 8) {
                int eval = EXP[k];
                int run;
                if (tmp < 0) {
                    run = (1 << eval) - 1;
                    k = k + 1 < 12 ? k + 1 : 12;
                    tmp <<= 1; bits -= 1;
                    run = run << 1;
                } else {
                    run = (int) (tmp >>> (63 - eval)) & ((1 << eval) - 1);
                    k = k - 1 > 0 ? k - 1 : 0;
                    tmp <<= eval + 1; bits -= eval + 1;
                    run = (run << 1) + 1;
                }
                eval = numRuns * 7;
                runs &= ~(0x3FL << eval);
                runs |= ((long) run) << eval;
                numRuns++;
            }
        }

        int getRun() {
            if (numRuns == 0) decode();
            int t = (int) (runs & 0x7F);
            runs >>>= 7;
            numRuns--;
            return t;
        }
    }

    /** A backward-growing segment (VLC, MagRef). */
    private static final class Rev {
        byte[] b; int pos; long tmp; int bits, size; boolean unstuff; final boolean zeros;

        Rev(boolean zeros) { this.zeros = zeros; }

        /** VLC: starts below the 12 bits holding Scup. */
        static Rev vlc(byte[] data, int off, int lcup, int scup) {
            Rev r = new Rev(false);
            r.b = data; r.pos = off + lcup - 2; r.size = scup - 2;
            int d = at(data, r.pos--);
            r.tmp = d >> 4;
            r.bits = 4 - ((r.tmp & 7) == 7 ? 1 : 0);
            r.unstuff = (d | 0xF) > 0x8F;
            int num = 1 + (r.pos & 3);
            int tnum = num < r.size ? num : r.size;
            for (int i = 0; i < tnum; i++) {
                long dd = at(data, r.pos--);
                int dBits = 8 - ((r.unstuff && ((dd & 0x7F) == 0x7F)) ? 1 : 0);
                r.tmp |= dd << r.bits;
                r.bits += dBits;
                r.unstuff = dd > 0x8F;
            }
            r.size -= tnum;
            r.read();
            return r;
        }

        static Rev mrp(byte[] data, int off, int lcup, int len2) {
            Rev r = new Rev(true);
            r.b = data; r.pos = off + lcup + len2 - 1; r.size = len2; r.unstuff = true;
            int num = 1 + (r.pos & 3);
            for (int i = 0; i < num; i++) {
                long d = (r.size-- > 0) ? at(data, r.pos--) : 0;
                int dBits = 8 - ((r.unstuff && ((d & 0x7F) == 0x7F)) ? 1 : 0);
                r.tmp |= d << r.bits;
                r.bits += dBits;
                r.unstuff = d > 0x8F;
            }
            r.read();
            return r;
        }

        void read() {
            if (bits > 32) return;
            int val = 0;
            if (size > 3) {
                val = at(b, pos - 3) | (at(b, pos - 2) << 8) | (at(b, pos - 1) << 16) | (at(b, pos) << 24);
                pos -= 4; size -= 4;
            } else if (size > 0) {
                int i = 24;
                while (size > 0) {
                    int v = at(b, pos--);
                    val |= v << i;
                    --size; i -= 8;
                }
            }
            int t = val >>> 24;
            int nb = 8 - ((unstuff && (((val >>> 24) & 0x7F) == 0x7F)) ? 1 : 0);
            boolean us = (val >>> 24) > 0x8F;
            t |= ((val >>> 16) & 0xFF) << nb;
            nb += 8 - ((us && (((val >>> 16) & 0x7F) == 0x7F)) ? 1 : 0);
            us = ((val >>> 16) & 0xFF) > 0x8F;
            t |= ((val >>> 8) & 0xFF) << nb;
            nb += 8 - ((us && (((val >>> 8) & 0x7F) == 0x7F)) ? 1 : 0);
            us = ((val >>> 8) & 0xFF) > 0x8F;
            t |= (val & 0xFF) << nb;
            nb += 8 - ((us && ((val & 0x7F) == 0x7F)) ? 1 : 0);
            us = (val & 0xFF) > 0x8F;
            tmp |= (t & 0xFFFFFFFFL) << bits;
            bits += nb;
            unstuff = us;
        }

        int fetch() {
            if (bits < 32) { read(); if (bits < 32) read(); }
            return (int) tmp;
        }

        int advance(int n) { tmp >>>= n; bits -= n; return (int) tmp; }
    }

    /** A forward-growing segment (MagSgn fed with 0xFF when exhausted, SigProp fed with 0). */
    private static final class Frwd {
        byte[] b; int pos; long tmp; int bits, unstuff, size; final int x;

        Frwd(byte[] data, int off, int size, int x) {
            this.b = data; this.pos = off; this.size = size; this.x = x;
            int num = 4 - (pos & 3);
            for (int i = 0; i < num; i++) {
                long d = size-- > 0 ? at(b, pos++) : x;
                this.size = size;
                tmp |= d << bits;
                bits += 8 - unstuff;
                unstuff = (d & 0xFF) == 0xFF ? 1 : 0;
            }
            this.size = size;
            read();
        }

        void read() {
            int val = 0;
            if (size > 3) {
                val = at(b, pos) | (at(b, pos + 1) << 8) | (at(b, pos + 2) << 16) | (at(b, pos + 3) << 24);
                pos += 4; size -= 4;
            } else if (size > 0) {
                int i = 0;
                val = x != 0 ? 0xFFFFFFFF : 0;
                while (size > 0) {
                    int v = at(b, pos++);
                    int m = ~(0xFF << i);
                    val = (val & m) | (v << i);
                    --size; i += 8;
                }
            } else val = x != 0 ? 0xFFFFFFFF : 0;
            int nb = 8 - unstuff;
            int t = val & 0xFF;
            int us = (val & 0xFF) == 0xFF ? 1 : 0;
            t |= ((val >>> 8) & 0xFF) << nb;
            nb += 8 - us;
            us = ((val >>> 8) & 0xFF) == 0xFF ? 1 : 0;
            t |= ((val >>> 16) & 0xFF) << nb;
            nb += 8 - us;
            us = ((val >>> 16) & 0xFF) == 0xFF ? 1 : 0;
            t |= ((val >>> 24) & 0xFF) << nb;
            nb += 8 - us;
            unstuff = ((val >>> 24) & 0xFF) == 0xFF ? 1 : 0;
            tmp |= (t & 0xFFFFFFFFL) << bits;
            bits += nb;
        }

        int fetch() {
            if (bits < 32) { read(); if (bits < 32) read(); }
            return (int) tmp;
        }

        void advance(int n) { tmp >>>= n; bits -= n; }
    }

    /**
     * @param data       code-block bytes (cleanup segment then the refinement segment)
     * @param off        where they start in data
     * @param out        output, row-major with the given stride (at least h rows)
     * @param missingMsbs missing MSBs (zero bit-planes plus any placeholder passes)
     * @param numPasses  1 (cleanup), 2 (+SigProp) or 3 (+MagRef)
     * @param len1       cleanup segment length; len2 the refinement segment length
     * @return false if the block is malformed (the caller leaves it as zeros)
     */
    public static boolean decode(byte[] data, int off, int[] out, int outOff, int stride, int missingMsbs, int numPasses,
                                 int len1, int len2, int width, int height, boolean stripeCausal) {
        if (numPasses > 1 && len2 == 0) numPasses = 1;
        if (numPasses > 3) return false;
        if (missingMsbs > 29) return false;
        if (missingMsbs == 29 && numPasses > 1) numPasses = 1;
        int p = 30 - missingMsbs;
        if (len1 < 2) return false;
        int lcup = len1;
        int scup = (at(data, off + lcup - 1) << 4) + (at(data, off + lcup - 2) & 0xF);
        if (scup < 2 || scup > lcup || scup > 4079) return false;
        // work in a private buffer with an even number of rows (the decoder writes sample pairs)
        int dstride = width;
        int[] dec = new int[dstride * (((height + 1) & ~1) + 4)];

        int sstr = ((width + 2) + 7) & ~7;
        int[] scratch = new int[sstr * ((height + 1) / 2 + 2) + 16];
        int mmsbp2 = missingMsbs + 2;
        {
            Mel mel = new Mel(data, off, lcup, scup);
            Rev vlc = Rev.vlc(data, off, lcup, scup);
            int run = mel.getRun();
            int vlcVal, cq = 0, sp = 0;
            for (int x = 0; x < width; sp += 4) {
                vlcVal = vlc.fetch();
                int t0 = VLC0[cq + (vlcVal & 0x7F)];
                if (cq == 0) {
                    run -= 2;
                    t0 = run == -1 ? t0 : 0;
                    if (run < 0) run = mel.getRun();
                }
                scratch[sp] = t0;
                x += 2;
                cq = ((t0 & 0x10) << 3) | ((t0 & 0xE0) << 2);
                vlcVal = vlc.advance(t0 & 7);
                int t1 = VLC0[cq + (vlcVal & 0x7F)];
                if (cq == 0 && x < width) {
                    run -= 2;
                    t1 = run == -1 ? t1 : 0;
                    if (run < 0) run = mel.getRun();
                }
                t1 = x < width ? t1 : 0;
                scratch[sp + 2] = t1;
                x += 2;
                cq = ((t1 & 0x10) << 3) | ((t1 & 0xE0) << 2);
                vlcVal = vlc.advance(t1 & 7);
                int mode = ((t0 & 0x8) << 3) | ((t1 & 0x8) << 4);
                if (mode == 0xC0) {
                    run -= 2;
                    mode += run == -1 ? 0x40 : 0;
                    if (run < 0) run = mel.getRun();
                }
                int e = UVLC0[mode + (vlcVal & 0x3F)];
                vlcVal = vlc.advance(e & 7);
                e >>>= 3;
                int len = e & 0xF;
                int tmp = vlcVal & ((1 << len) - 1);
                vlcVal = vlc.advance(len);
                e >>>= 4;
                len = e & 7;
                e >>>= 3;
                scratch[sp + 1] = (1 + (e & 7) + (tmp & ~(0xFF << len))) & 0xFFFF;
                scratch[sp + 3] = (1 + (e >>> 3) + (tmp >>> len)) & 0xFFFF;
            }
            scratch[sp] = scratch[sp + 1] = 0;
            for (int y = 2; y < height; y += 2) {
                cq = 0;
                sp = (y >> 1) * sstr;
                for (int x = 0; x < width; sp += 4) {
                    cq |= (scratch[sp - sstr] & 0xA0) << 2;
                    cq |= (scratch[sp + 2 - sstr] & 0x20) << 4;
                    vlcVal = vlc.fetch();
                    int t0 = VLC1[cq + (vlcVal & 0x7F)];
                    if (cq == 0) {
                        run -= 2;
                        t0 = run == -1 ? t0 : 0;
                        if (run < 0) run = mel.getRun();
                    }
                    scratch[sp] = t0;
                    x += 2;
                    cq = ((t0 & 0x40) << 2) | ((t0 & 0x80) << 1);
                    cq |= scratch[sp - sstr] & 0x80;
                    cq |= (scratch[sp + 2 - sstr] & 0xA0) << 2;
                    cq |= (scratch[sp + 4 - sstr] & 0x20) << 4;
                    vlcVal = vlc.advance(t0 & 7);
                    int t1 = VLC1[cq + (vlcVal & 0x7F)];
                    if (cq == 0 && x < width) {
                        run -= 2;
                        t1 = run == -1 ? t1 : 0;
                        if (run < 0) run = mel.getRun();
                    }
                    t1 = x < width ? t1 : 0;
                    scratch[sp + 2] = t1;
                    x += 2;
                    cq = ((t1 & 0x40) << 2) | ((t1 & 0x80) << 1);
                    cq |= scratch[sp + 2 - sstr] & 0x80;
                    vlcVal = vlc.advance(t1 & 7);
                    int mode = ((t0 & 0x8) << 3) | ((t1 & 0x8) << 4);
                    int e = UVLC1[mode + (vlcVal & 0x3F)];
                    vlcVal = vlc.advance(e & 7);
                    e >>>= 3;
                    int len = e & 0xF;
                    int tmp = vlcVal & ((1 << len) - 1);
                    vlcVal = vlc.advance(len);
                    e >>>= 4;
                    len = e & 7;
                    e >>>= 3;
                    scratch[sp + 1] = ((e & 7) + (tmp & ~(0xFF << len))) & 0xFFFF;
                    scratch[sp + 3] = ((e >>> 3) + (tmp >>> len)) & 0xFFFF;
                }
                scratch[sp] = scratch[sp + 1] = 0;
            }
        }
        {
            int[] vn = new int[width / 2 + 8];
            Frwd ms = new Frwd(data, off, lcup - scup, 0xFF);
            int prevVn = 0;
            for (int y = 0; y < height; y += 2) {
                int sp = (y >> 1) * sstr, vp = 0, dp = y * dstride;
                prevVn = 0;
                for (int x = 0; x < width; sp += 2, ++vp) {
                    int inf = scratch[sp];
                    int Uq;
                    if (y == 0) Uq = scratch[sp + 1];
                    else {
                        int gamma = inf & 0xF0; gamma &= gamma - 0x10;
                        int emax = vn[vp] | vn[vp + 1];
                        emax = 31 - Integer.numberOfLeadingZeros(emax | 2);
                        int kappa = gamma != 0 ? emax : 1;
                        Uq = scratch[sp + 1] + kappa;
                    }
                    if (Uq > mmsbp2) return false;
                    int v0 = 0;
                    dec[dp] = sample(ms, inf, 0, Uq, p, null);
                    int[] vOut = new int[1];
                    dec[dp + dstride] = sample(ms, inf, 1, Uq, p, vOut);
                    v0 = vOut[0];
                    vn[vp] = prevVn | v0;
                    prevVn = 0;
                    ++dp;
                    if (++x >= width) { ++vp; break; }
                    dec[dp] = sample(ms, inf, 2, Uq, p, null);
                    vOut[0] = 0;
                    dec[dp + dstride] = sample(ms, inf, 3, Uq, p, vOut);
                    prevVn = vOut[0];
                    ++dp;
                    ++x;
                }
                vn[vp] = prevVn;
            }
        }
        if (numPasses > 1) {
            int[] sigma = scratch;   // reused: the quad info is no longer needed once rebuilt below
            int mstr = (width + 3) >> 2;
            mstr = ((mstr + 2) + 7) & ~7;
            int[] sig = new int[mstr * ((height + 3) / 4 + 2) + 8];
            {
                int y;
                for (y = 0; y < height; y += 4) {
                    int sp = (y >> 1) * sstr, dp = (y >> 2) * mstr;
                    for (int x = 0; x < width; x += 4, sp += 4, ++dp) {
                        int a0 = sigma[sp], a2 = sigma[sp + 2], b0 = sp + sstr < sigma.length ? sigma[sp + sstr] : 0, b2 = sp + 2 + sstr < sigma.length ? sigma[sp + 2 + sstr] : 0;
                        int t0 = ((a0 & 0x30) >> 4) | ((a0 & 0xC0) >> 2);
                        t0 |= ((a2 & 0x30) << 4) | ((a2 & 0xC0) << 6);
                        int t1 = ((b0 & 0x30) >> 2) | (b0 & 0xC0);
                        t1 |= ((b2 & 0x30) << 6) | ((b2 & 0xC0) << 8);
                        sig[dp] = (t0 | t1) & 0xFFFF;
                    }
                    sig[dp] = 0;
                }
                int dp = (y >> 2) * mstr;
                for (int x = 0; x < width; x += 4, ++dp) sig[dp] = 0;
                sig[dp] = 0;
            }
            {
                int[] prevRowSig = new int[mstr + 8];
                Frwd sp2 = new Frwd(data, off + len1, len2, 0);
                for (int y = 0; y < height; y += 4) {
                    int pattern = 0xFFFF;
                    if (height - y < 4) { pattern = 0x7777; if (height - y < 3) { pattern = 0x3333; if (height - y < 2) pattern = 0x1111; } }
                    int prev = 0, ps = 0, cur = (y >> 2) * mstr, dpp = y * dstride;
                    for (int x = 0; x < width; x += 4, ++cur, ++ps) {
                        int s = x + 4 - width;
                        if (s < 0) s = 0;
                        pattern = pattern >>> (s * 4);
                        int psv = (prevRowSig[ps] & 0xFFFF) | ((prevRowSig[ps + 1] & 0xFFFF) << 16);
                        int nsv = (sig[cur + mstr] & 0xFFFF) | ((sig[cur + mstr + 1] & 0xFFFF) << 16);
                        int u = (psv & 0x88888888) >>> 3;
                        if (!stripeCausal) u |= (nsv & 0x11111111) << 3;
                        int cs = (sig[cur] & 0xFFFF) | ((sig[cur + 1] & 0xFFFF) << 16);
                        int mbr = cs;
                        mbr |= (cs & 0x77777777) << 1;
                        mbr |= (cs & 0xEEEEEEEE) >>> 1;
                        mbr |= u;
                        int t = mbr;
                        mbr |= t << 4;
                        mbr |= t >>> 4;
                        mbr |= prev >>> 12;
                        mbr &= pattern;
                        mbr &= ~cs;
                        int newSig = mbr;
                        if (newSig != 0) {
                            int cwd = sp2.fetch();
                            int cnt = 0, colMask = 0xF, invSig = ~cs & pattern;
                            for (int i = 0; i < 16; i += 4, colMask <<= 4) {
                                if ((colMask & newSig) == 0) continue;
                                int sm = 0x1111 & colMask;
                                if ((newSig & sm) != 0) { newSig &= ~sm; if ((cwd & 1) != 0) newSig |= (0x33 << i) & invSig; cwd >>>= 1; ++cnt; }
                                sm <<= 1;
                                if ((newSig & sm) != 0) { newSig &= ~sm; if ((cwd & 1) != 0) newSig |= (0x76 << i) & invSig; cwd >>>= 1; ++cnt; }
                                sm <<= 1;
                                if ((newSig & sm) != 0) { newSig &= ~sm; if ((cwd & 1) != 0) newSig |= (0xEC << i) & invSig; cwd >>>= 1; ++cnt; }
                                sm <<= 1;
                                if ((newSig & sm) != 0) { newSig &= ~sm; if ((cwd & 1) != 0) newSig |= (0xC8 << i) & invSig; cwd >>>= 1; ++cnt; }
                            }
                            if (newSig != 0) {
                                int dp = dpp + x;
                                int val = 3 << (p - 2);
                                colMask = 0xF;
                                for (int i = 0; i < 4; ++i, ++dp, colMask <<= 4) {
                                    if ((colMask & newSig) == 0) continue;
                                    int sm = 0x1111 & colMask;
                                    if ((newSig & sm) != 0) { dec[dp] = (cwd << 31) | val; cwd >>>= 1; ++cnt; }
                                    sm += sm;
                                    if ((newSig & sm) != 0) { dec[dp + dstride] = (cwd << 31) | val; cwd >>>= 1; ++cnt; }
                                    sm += sm;
                                    if ((newSig & sm) != 0) { dec[dp + 2 * dstride] = (cwd << 31) | val; cwd >>>= 1; ++cnt; }
                                    sm += sm;
                                    if ((newSig & sm) != 0) { dec[dp + 3 * dstride] = (cwd << 31) | val; cwd >>>= 1; ++cnt; }
                                }
                            }
                            sp2.advance(cnt);
                        }
                        newSig |= cs;
                        prevRowSig[ps] = newSig & 0xFFFF;
                        t = newSig;
                        newSig |= (t & 0x7777) << 1;
                        newSig |= (t & 0xEEEE) >>> 1;
                        prev = newSig | u;
                        prev &= 0xF000;
                    }
                }
            }
            if (numPasses > 2) {
                Rev mr = Rev.mrp(data, off, len1, len2);
                for (int y = 0; y < height; y += 4) {
                    int cur = (y >> 2) * mstr, dpp = y * dstride;
                    int half = 1 << (p - 2);
                    for (int i = 0; i < width; i += 8, cur += 2) {
                        int cwd = mr.fetch();
                        int sg = (sig[cur] & 0xFFFF) | ((sig[cur + 1] & 0xFFFF) << 16);
                        int colMask = 0xF;
                        if (sg != 0) {
                            for (int j = 0; j < 8; ++j) {
                                if ((sg & colMask) != 0) {
                                    int dp = dpp + i + j;
                                    int sm = 0x11111111 & colMask;
                                    for (int k = 0; k < 4; ++k) {
                                        if ((sg & sm) != 0) {
                                            int sym = cwd & 1;
                                            sym = (1 - sym) << (p - 1);
                                            sym |= half;
                                            dec[dp] ^= sym;
                                            cwd >>>= 1;
                                        }
                                        sm += sm;
                                        dp += dstride;
                                    }
                                }
                                colMask <<= 4;
                            }
                        }
                        mr.advance(Integer.bitCount(sg));
                    }
                }
            }
        }
        for (int y = 0; y < height; y++) System.arraycopy(dec, y * dstride, out, outOff + y * stride, width);
        return true;
    }

    /** One sample of a quad from MagSgn: returns its value; vOut[0] gets v_n (for the exponent of the next row). */
    private static int sample(Frwd ms, int inf, int bit, int Uq, int p, int[] vOut) {
        if ((inf & (1 << (4 + bit))) == 0) return 0;
        int msVal = ms.fetch();
        int mN = Uq - ((inf >> (12 + bit)) & 1);
        ms.advance(mN);
        int val = msVal << 31;
        int vN = mN >= 32 ? msVal : msVal & ((1 << mN) - 1);
        vN |= ((inf >> (8 + bit)) & 1) << mN;
        vN |= 1;
        val |= (vN + 2) << (p - 1);
        if (vOut != null) vOut[0] = vN;
        return val;
    }
}
