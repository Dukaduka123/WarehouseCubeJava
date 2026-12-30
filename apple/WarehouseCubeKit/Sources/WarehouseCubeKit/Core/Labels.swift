import Foundation

/**
 * Text rules for labels, barcodes and the keys freight records are matched by: runs of white
 * space count as one blank, and upper and lower case are the same letter in every script
 * (full case folding: "Straße" and "STRASSE" are the same).
 */
enum Labels {

    /** Code point to the text it folds to, for every character that does not fold to itself. */
    // PORT: `try!`, because a `static let` cannot throw; the table is part of the program and
    // every row of it is a row of hexadecimal numbers.
    private static let FOLD: JMap<Int, String> = try! load()

    // PORT: Java reads the table from the resource file `casefold.txt` that lies beside the
    // class (and stops with "The case folding table is missing." when it is not there). The
    // package has no resource files, so the rows of that file are here, in `CASEFOLD` at the end
    // of this file, row for row; they are read the same way.
    private static func load() throws -> JMap<Int, String> {
        let out = JMap<Int, String>()
        for row in CASEFOLD.jSplit("\n") {
            if row.isEmpty {
                continue
            }
            let tab: Int = row.jIndexOf(UInt16(9))           // '\t'
            let to = StringBuilder()
            for hex in row.jSubstring(tab + 1).jSplit(" ") {
                to.appendCodePoint(try jParseInt(hex, 16))
            }
            out.put(try jParseInt(row.jSubstring(0, tab), 16), to.toString())
        }
        return out
    }

    /** The text with every character folded, for comparing without regard to case. */
    static func casefold(_ s: String) -> String {
        var b: StringBuilder? = nil
        var i = 0
        for c in jCodePoints(s) {
            let to: String? = FOLD.get(c)
            if to != nil && b == nil {
                b = StringBuilder(s.jSubstring(0, i))
            }
            if b != nil {
                if to != nil {
                    b!.append(to!)
                } else {
                    b!.appendCodePoint(c)
                }
            }
            i += c >= 0x10000 ? 2 : 1                        // Character.charCount(c)
        }
        return b == nil ? s : b!.toString()
    }

    /** Every run of white space replaced by one blank. */
    static func collapse(_ s: String) throws -> String {
        let b = StringBuilder()
        var inRun = false
        for c in jCodePoints(s) {
            if try Values.isSpace(c) {
                if !inRun {
                    b.append(UInt16(32))                     // ' '
                }
                inRun = true
            } else {
                b.appendCodePoint(c)
                inRun = false
            }
        }
        return b.toString()
    }

    /** The first `n` characters (code points) of the text. */
    static func first(_ s: String, _ n: Int) -> String {
        if s.jLength() <= n {
            return s
        }
        let points = jCodePoints(s)
        if points.count <= n {
            return s
        }
        // s.offsetByCodePoints(0, n)
        var offset = 0
        for k in 0..<n {
            offset += points[k] >= 0x10000 ? 2 : 1
        }
        return s.jSubstring(0, offset)
    }

    /** The rows of `casefold.txt`: a code point, a tab, and the code points it folds to, in hexadecimal. */
    private static let CASEFOLD: String = """
        41\t61
        42\t62
        43\t63
        44\t64
        45\t65
        46\t66
        47\t67
        48\t68
        49\t69
        4A\t6A
        4B\t6B
        4C\t6C
        4D\t6D
        4E\t6E
        4F\t6F
        50\t70
        51\t71
        52\t72
        53\t73
        54\t74
        55\t75
        56\t76
        57\t77
        58\t78
        59\t79
        5A\t7A
        B5\t3BC
        C0\tE0
        C1\tE1
        C2\tE2
        C3\tE3
        C4\tE4
        C5\tE5
        C6\tE6
        C7\tE7
        C8\tE8
        C9\tE9
        CA\tEA
        CB\tEB
        CC\tEC
        CD\tED
        CE\tEE
        CF\tEF
        D0\tF0
        D1\tF1
        D2\tF2
        D3\tF3
        D4\tF4
        D5\tF5
        D6\tF6
        D8\tF8
        D9\tF9
        DA\tFA
        DB\tFB
        DC\tFC
        DD\tFD
        DE\tFE
        DF\t73 73
        100\t101
        102\t103
        104\t105
        106\t107
        108\t109
        10A\t10B
        10C\t10D
        10E\t10F
        110\t111
        112\t113
        114\t115
        116\t117
        118\t119
        11A\t11B
        11C\t11D
        11E\t11F
        120\t121
        122\t123
        124\t125
        126\t127
        128\t129
        12A\t12B
        12C\t12D
        12E\t12F
        130\t69 307
        132\t133
        134\t135
        136\t137
        139\t13A
        13B\t13C
        13D\t13E
        13F\t140
        141\t142
        143\t144
        145\t146
        147\t148
        149\t2BC 6E
        14A\t14B
        14C\t14D
        14E\t14F
        150\t151
        152\t153
        154\t155
        156\t157
        158\t159
        15A\t15B
        15C\t15D
        15E\t15F
        160\t161
        162\t163
        164\t165
        166\t167
        168\t169
        16A\t16B
        16C\t16D
        16E\t16F
        170\t171
        172\t173
        174\t175
        176\t177
        178\tFF
        179\t17A
        17B\t17C
        17D\t17E
        17F\t73
        181\t253
        182\t183
        184\t185
        186\t254
        187\t188
        189\t256
        18A\t257
        18B\t18C
        18E\t1DD
        18F\t259
        190\t25B
        191\t192
        193\t260
        194\t263
        196\t269
        197\t268
        198\t199
        19C\t26F
        19D\t272
        19F\t275
        1A0\t1A1
        1A2\t1A3
        1A4\t1A5
        1A6\t280
        1A7\t1A8
        1A9\t283
        1AC\t1AD
        1AE\t288
        1AF\t1B0
        1B1\t28A
        1B2\t28B
        1B3\t1B4
        1B5\t1B6
        1B7\t292
        1B8\t1B9
        1BC\t1BD
        1C4\t1C6
        1C5\t1C6
        1C7\t1C9
        1C8\t1C9
        1CA\t1CC
        1CB\t1CC
        1CD\t1CE
        1CF\t1D0
        1D1\t1D2
        1D3\t1D4
        1D5\t1D6
        1D7\t1D8
        1D9\t1DA
        1DB\t1DC
        1DE\t1DF
        1E0\t1E1
        1E2\t1E3
        1E4\t1E5
        1E6\t1E7
        1E8\t1E9
        1EA\t1EB
        1EC\t1ED
        1EE\t1EF
        1F0\t6A 30C
        1F1\t1F3
        1F2\t1F3
        1F4\t1F5
        1F6\t195
        1F7\t1BF
        1F8\t1F9
        1FA\t1FB
        1FC\t1FD
        1FE\t1FF
        200\t201
        202\t203
        204\t205
        206\t207
        208\t209
        20A\t20B
        20C\t20D
        20E\t20F
        210\t211
        212\t213
        214\t215
        216\t217
        218\t219
        21A\t21B
        21C\t21D
        21E\t21F
        220\t19E
        222\t223
        224\t225
        226\t227
        228\t229
        22A\t22B
        22C\t22D
        22E\t22F
        230\t231
        232\t233
        23A\t2C65
        23B\t23C
        23D\t19A
        23E\t2C66
        241\t242
        243\t180
        244\t289
        245\t28C
        246\t247
        248\t249
        24A\t24B
        24C\t24D
        24E\t24F
        345\t3B9
        370\t371
        372\t373
        376\t377
        37F\t3F3
        386\t3AC
        388\t3AD
        389\t3AE
        38A\t3AF
        38C\t3CC
        38E\t3CD
        38F\t3CE
        390\t3B9 308 301
        391\t3B1
        392\t3B2
        393\t3B3
        394\t3B4
        395\t3B5
        396\t3B6
        397\t3B7
        398\t3B8
        399\t3B9
        39A\t3BA
        39B\t3BB
        39C\t3BC
        39D\t3BD
        39E\t3BE
        39F\t3BF
        3A0\t3C0
        3A1\t3C1
        3A3\t3C3
        3A4\t3C4
        3A5\t3C5
        3A6\t3C6
        3A7\t3C7
        3A8\t3C8
        3A9\t3C9
        3AA\t3CA
        3AB\t3CB
        3B0\t3C5 308 301
        3C2\t3C3
        3CF\t3D7
        3D0\t3B2
        3D1\t3B8
        3D5\t3C6
        3D6\t3C0
        3D8\t3D9
        3DA\t3DB
        3DC\t3DD
        3DE\t3DF
        3E0\t3E1
        3E2\t3E3
        3E4\t3E5
        3E6\t3E7
        3E8\t3E9
        3EA\t3EB
        3EC\t3ED
        3EE\t3EF
        3F0\t3BA
        3F1\t3C1
        3F4\t3B8
        3F5\t3B5
        3F7\t3F8
        3F9\t3F2
        3FA\t3FB
        3FD\t37B
        3FE\t37C
        3FF\t37D
        400\t450
        401\t451
        402\t452
        403\t453
        404\t454
        405\t455
        406\t456
        407\t457
        408\t458
        409\t459
        40A\t45A
        40B\t45B
        40C\t45C
        40D\t45D
        40E\t45E
        40F\t45F
        410\t430
        411\t431
        412\t432
        413\t433
        414\t434
        415\t435
        416\t436
        417\t437
        418\t438
        419\t439
        41A\t43A
        41B\t43B
        41C\t43C
        41D\t43D
        41E\t43E
        41F\t43F
        420\t440
        421\t441
        422\t442
        423\t443
        424\t444
        425\t445
        426\t446
        427\t447
        428\t448
        429\t449
        42A\t44A
        42B\t44B
        42C\t44C
        42D\t44D
        42E\t44E
        42F\t44F
        460\t461
        462\t463
        464\t465
        466\t467
        468\t469
        46A\t46B
        46C\t46D
        46E\t46F
        470\t471
        472\t473
        474\t475
        476\t477
        478\t479
        47A\t47B
        47C\t47D
        47E\t47F
        480\t481
        48A\t48B
        48C\t48D
        48E\t48F
        490\t491
        492\t493
        494\t495
        496\t497
        498\t499
        49A\t49B
        49C\t49D
        49E\t49F
        4A0\t4A1
        4A2\t4A3
        4A4\t4A5
        4A6\t4A7
        4A8\t4A9
        4AA\t4AB
        4AC\t4AD
        4AE\t4AF
        4B0\t4B1
        4B2\t4B3
        4B4\t4B5
        4B6\t4B7
        4B8\t4B9
        4BA\t4BB
        4BC\t4BD
        4BE\t4BF
        4C0\t4CF
        4C1\t4C2
        4C3\t4C4
        4C5\t4C6
        4C7\t4C8
        4C9\t4CA
        4CB\t4CC
        4CD\t4CE
        4D0\t4D1
        4D2\t4D3
        4D4\t4D5
        4D6\t4D7
        4D8\t4D9
        4DA\t4DB
        4DC\t4DD
        4DE\t4DF
        4E0\t4E1
        4E2\t4E3
        4E4\t4E5
        4E6\t4E7
        4E8\t4E9
        4EA\t4EB
        4EC\t4ED
        4EE\t4EF
        4F0\t4F1
        4F2\t4F3
        4F4\t4F5
        4F6\t4F7
        4F8\t4F9
        4FA\t4FB
        4FC\t4FD
        4FE\t4FF
        500\t501
        502\t503
        504\t505
        506\t507
        508\t509
        50A\t50B
        50C\t50D
        50E\t50F
        510\t511
        512\t513
        514\t515
        516\t517
        518\t519
        51A\t51B
        51C\t51D
        51E\t51F
        520\t521
        522\t523
        524\t525
        526\t527
        528\t529
        52A\t52B
        52C\t52D
        52E\t52F
        531\t561
        532\t562
        533\t563
        534\t564
        535\t565
        536\t566
        537\t567
        538\t568
        539\t569
        53A\t56A
        53B\t56B
        53C\t56C
        53D\t56D
        53E\t56E
        53F\t56F
        540\t570
        541\t571
        542\t572
        543\t573
        544\t574
        545\t575
        546\t576
        547\t577
        548\t578
        549\t579
        54A\t57A
        54B\t57B
        54C\t57C
        54D\t57D
        54E\t57E
        54F\t57F
        550\t580
        551\t581
        552\t582
        553\t583
        554\t584
        555\t585
        556\t586
        587\t565 582
        10A0\t2D00
        10A1\t2D01
        10A2\t2D02
        10A3\t2D03
        10A4\t2D04
        10A5\t2D05
        10A6\t2D06
        10A7\t2D07
        10A8\t2D08
        10A9\t2D09
        10AA\t2D0A
        10AB\t2D0B
        10AC\t2D0C
        10AD\t2D0D
        10AE\t2D0E
        10AF\t2D0F
        10B0\t2D10
        10B1\t2D11
        10B2\t2D12
        10B3\t2D13
        10B4\t2D14
        10B5\t2D15
        10B6\t2D16
        10B7\t2D17
        10B8\t2D18
        10B9\t2D19
        10BA\t2D1A
        10BB\t2D1B
        10BC\t2D1C
        10BD\t2D1D
        10BE\t2D1E
        10BF\t2D1F
        10C0\t2D20
        10C1\t2D21
        10C2\t2D22
        10C3\t2D23
        10C4\t2D24
        10C5\t2D25
        10C7\t2D27
        10CD\t2D2D
        13F8\t13F0
        13F9\t13F1
        13FA\t13F2
        13FB\t13F3
        13FC\t13F4
        13FD\t13F5
        1C80\t432
        1C81\t434
        1C82\t43E
        1C83\t441
        1C84\t442
        1C85\t442
        1C86\t44A
        1C87\t463
        1C88\tA64B
        1C90\t10D0
        1C91\t10D1
        1C92\t10D2
        1C93\t10D3
        1C94\t10D4
        1C95\t10D5
        1C96\t10D6
        1C97\t10D7
        1C98\t10D8
        1C99\t10D9
        1C9A\t10DA
        1C9B\t10DB
        1C9C\t10DC
        1C9D\t10DD
        1C9E\t10DE
        1C9F\t10DF
        1CA0\t10E0
        1CA1\t10E1
        1CA2\t10E2
        1CA3\t10E3
        1CA4\t10E4
        1CA5\t10E5
        1CA6\t10E6
        1CA7\t10E7
        1CA8\t10E8
        1CA9\t10E9
        1CAA\t10EA
        1CAB\t10EB
        1CAC\t10EC
        1CAD\t10ED
        1CAE\t10EE
        1CAF\t10EF
        1CB0\t10F0
        1CB1\t10F1
        1CB2\t10F2
        1CB3\t10F3
        1CB4\t10F4
        1CB5\t10F5
        1CB6\t10F6
        1CB7\t10F7
        1CB8\t10F8
        1CB9\t10F9
        1CBA\t10FA
        1CBD\t10FD
        1CBE\t10FE
        1CBF\t10FF
        1E00\t1E01
        1E02\t1E03
        1E04\t1E05
        1E06\t1E07
        1E08\t1E09
        1E0A\t1E0B
        1E0C\t1E0D
        1E0E\t1E0F
        1E10\t1E11
        1E12\t1E13
        1E14\t1E15
        1E16\t1E17
        1E18\t1E19
        1E1A\t1E1B
        1E1C\t1E1D
        1E1E\t1E1F
        1E20\t1E21
        1E22\t1E23
        1E24\t1E25
        1E26\t1E27
        1E28\t1E29
        1E2A\t1E2B
        1E2C\t1E2D
        1E2E\t1E2F
        1E30\t1E31
        1E32\t1E33
        1E34\t1E35
        1E36\t1E37
        1E38\t1E39
        1E3A\t1E3B
        1E3C\t1E3D
        1E3E\t1E3F
        1E40\t1E41
        1E42\t1E43
        1E44\t1E45
        1E46\t1E47
        1E48\t1E49
        1E4A\t1E4B
        1E4C\t1E4D
        1E4E\t1E4F
        1E50\t1E51
        1E52\t1E53
        1E54\t1E55
        1E56\t1E57
        1E58\t1E59
        1E5A\t1E5B
        1E5C\t1E5D
        1E5E\t1E5F
        1E60\t1E61
        1E62\t1E63
        1E64\t1E65
        1E66\t1E67
        1E68\t1E69
        1E6A\t1E6B
        1E6C\t1E6D
        1E6E\t1E6F
        1E70\t1E71
        1E72\t1E73
        1E74\t1E75
        1E76\t1E77
        1E78\t1E79
        1E7A\t1E7B
        1E7C\t1E7D
        1E7E\t1E7F
        1E80\t1E81
        1E82\t1E83
        1E84\t1E85
        1E86\t1E87
        1E88\t1E89
        1E8A\t1E8B
        1E8C\t1E8D
        1E8E\t1E8F
        1E90\t1E91
        1E92\t1E93
        1E94\t1E95
        1E96\t68 331
        1E97\t74 308
        1E98\t77 30A
        1E99\t79 30A
        1E9A\t61 2BE
        1E9B\t1E61
        1E9E\t73 73
        1EA0\t1EA1
        1EA2\t1EA3
        1EA4\t1EA5
        1EA6\t1EA7
        1EA8\t1EA9
        1EAA\t1EAB
        1EAC\t1EAD
        1EAE\t1EAF
        1EB0\t1EB1
        1EB2\t1EB3
        1EB4\t1EB5
        1EB6\t1EB7
        1EB8\t1EB9
        1EBA\t1EBB
        1EBC\t1EBD
        1EBE\t1EBF
        1EC0\t1EC1
        1EC2\t1EC3
        1EC4\t1EC5
        1EC6\t1EC7
        1EC8\t1EC9
        1ECA\t1ECB
        1ECC\t1ECD
        1ECE\t1ECF
        1ED0\t1ED1
        1ED2\t1ED3
        1ED4\t1ED5
        1ED6\t1ED7
        1ED8\t1ED9
        1EDA\t1EDB
        1EDC\t1EDD
        1EDE\t1EDF
        1EE0\t1EE1
        1EE2\t1EE3
        1EE4\t1EE5
        1EE6\t1EE7
        1EE8\t1EE9
        1EEA\t1EEB
        1EEC\t1EED
        1EEE\t1EEF
        1EF0\t1EF1
        1EF2\t1EF3
        1EF4\t1EF5
        1EF6\t1EF7
        1EF8\t1EF9
        1EFA\t1EFB
        1EFC\t1EFD
        1EFE\t1EFF
        1F08\t1F00
        1F09\t1F01
        1F0A\t1F02
        1F0B\t1F03
        1F0C\t1F04
        1F0D\t1F05
        1F0E\t1F06
        1F0F\t1F07
        1F18\t1F10
        1F19\t1F11
        1F1A\t1F12
        1F1B\t1F13
        1F1C\t1F14
        1F1D\t1F15
        1F28\t1F20
        1F29\t1F21
        1F2A\t1F22
        1F2B\t1F23
        1F2C\t1F24
        1F2D\t1F25
        1F2E\t1F26
        1F2F\t1F27
        1F38\t1F30
        1F39\t1F31
        1F3A\t1F32
        1F3B\t1F33
        1F3C\t1F34
        1F3D\t1F35
        1F3E\t1F36
        1F3F\t1F37
        1F48\t1F40
        1F49\t1F41
        1F4A\t1F42
        1F4B\t1F43
        1F4C\t1F44
        1F4D\t1F45
        1F50\t3C5 313
        1F52\t3C5 313 300
        1F54\t3C5 313 301
        1F56\t3C5 313 342
        1F59\t1F51
        1F5B\t1F53
        1F5D\t1F55
        1F5F\t1F57
        1F68\t1F60
        1F69\t1F61
        1F6A\t1F62
        1F6B\t1F63
        1F6C\t1F64
        1F6D\t1F65
        1F6E\t1F66
        1F6F\t1F67
        1F80\t1F00 3B9
        1F81\t1F01 3B9
        1F82\t1F02 3B9
        1F83\t1F03 3B9
        1F84\t1F04 3B9
        1F85\t1F05 3B9
        1F86\t1F06 3B9
        1F87\t1F07 3B9
        1F88\t1F00 3B9
        1F89\t1F01 3B9
        1F8A\t1F02 3B9
        1F8B\t1F03 3B9
        1F8C\t1F04 3B9
        1F8D\t1F05 3B9
        1F8E\t1F06 3B9
        1F8F\t1F07 3B9
        1F90\t1F20 3B9
        1F91\t1F21 3B9
        1F92\t1F22 3B9
        1F93\t1F23 3B9
        1F94\t1F24 3B9
        1F95\t1F25 3B9
        1F96\t1F26 3B9
        1F97\t1F27 3B9
        1F98\t1F20 3B9
        1F99\t1F21 3B9
        1F9A\t1F22 3B9
        1F9B\t1F23 3B9
        1F9C\t1F24 3B9
        1F9D\t1F25 3B9
        1F9E\t1F26 3B9
        1F9F\t1F27 3B9
        1FA0\t1F60 3B9
        1FA1\t1F61 3B9
        1FA2\t1F62 3B9
        1FA3\t1F63 3B9
        1FA4\t1F64 3B9
        1FA5\t1F65 3B9
        1FA6\t1F66 3B9
        1FA7\t1F67 3B9
        1FA8\t1F60 3B9
        1FA9\t1F61 3B9
        1FAA\t1F62 3B9
        1FAB\t1F63 3B9
        1FAC\t1F64 3B9
        1FAD\t1F65 3B9
        1FAE\t1F66 3B9
        1FAF\t1F67 3B9
        1FB2\t1F70 3B9
        1FB3\t3B1 3B9
        1FB4\t3AC 3B9
        1FB6\t3B1 342
        1FB7\t3B1 342 3B9
        1FB8\t1FB0
        1FB9\t1FB1
        1FBA\t1F70
        1FBB\t1F71
        1FBC\t3B1 3B9
        1FBE\t3B9
        1FC2\t1F74 3B9
        1FC3\t3B7 3B9
        1FC4\t3AE 3B9
        1FC6\t3B7 342
        1FC7\t3B7 342 3B9
        1FC8\t1F72
        1FC9\t1F73
        1FCA\t1F74
        1FCB\t1F75
        1FCC\t3B7 3B9
        1FD2\t3B9 308 300
        1FD3\t3B9 308 301
        1FD6\t3B9 342
        1FD7\t3B9 308 342
        1FD8\t1FD0
        1FD9\t1FD1
        1FDA\t1F76
        1FDB\t1F77
        1FE2\t3C5 308 300
        1FE3\t3C5 308 301
        1FE4\t3C1 313
        1FE6\t3C5 342
        1FE7\t3C5 308 342
        1FE8\t1FE0
        1FE9\t1FE1
        1FEA\t1F7A
        1FEB\t1F7B
        1FEC\t1FE5
        1FF2\t1F7C 3B9
        1FF3\t3C9 3B9
        1FF4\t3CE 3B9
        1FF6\t3C9 342
        1FF7\t3C9 342 3B9
        1FF8\t1F78
        1FF9\t1F79
        1FFA\t1F7C
        1FFB\t1F7D
        1FFC\t3C9 3B9
        2126\t3C9
        212A\t6B
        212B\tE5
        2132\t214E
        2160\t2170
        2161\t2171
        2162\t2172
        2163\t2173
        2164\t2174
        2165\t2175
        2166\t2176
        2167\t2177
        2168\t2178
        2169\t2179
        216A\t217A
        216B\t217B
        216C\t217C
        216D\t217D
        216E\t217E
        216F\t217F
        2183\t2184
        24B6\t24D0
        24B7\t24D1
        24B8\t24D2
        24B9\t24D3
        24BA\t24D4
        24BB\t24D5
        24BC\t24D6
        24BD\t24D7
        24BE\t24D8
        24BF\t24D9
        24C0\t24DA
        24C1\t24DB
        24C2\t24DC
        24C3\t24DD
        24C4\t24DE
        24C5\t24DF
        24C6\t24E0
        24C7\t24E1
        24C8\t24E2
        24C9\t24E3
        24CA\t24E4
        24CB\t24E5
        24CC\t24E6
        24CD\t24E7
        24CE\t24E8
        24CF\t24E9
        2C00\t2C30
        2C01\t2C31
        2C02\t2C32
        2C03\t2C33
        2C04\t2C34
        2C05\t2C35
        2C06\t2C36
        2C07\t2C37
        2C08\t2C38
        2C09\t2C39
        2C0A\t2C3A
        2C0B\t2C3B
        2C0C\t2C3C
        2C0D\t2C3D
        2C0E\t2C3E
        2C0F\t2C3F
        2C10\t2C40
        2C11\t2C41
        2C12\t2C42
        2C13\t2C43
        2C14\t2C44
        2C15\t2C45
        2C16\t2C46
        2C17\t2C47
        2C18\t2C48
        2C19\t2C49
        2C1A\t2C4A
        2C1B\t2C4B
        2C1C\t2C4C
        2C1D\t2C4D
        2C1E\t2C4E
        2C1F\t2C4F
        2C20\t2C50
        2C21\t2C51
        2C22\t2C52
        2C23\t2C53
        2C24\t2C54
        2C25\t2C55
        2C26\t2C56
        2C27\t2C57
        2C28\t2C58
        2C29\t2C59
        2C2A\t2C5A
        2C2B\t2C5B
        2C2C\t2C5C
        2C2D\t2C5D
        2C2E\t2C5E
        2C2F\t2C5F
        2C60\t2C61
        2C62\t26B
        2C63\t1D7D
        2C64\t27D
        2C67\t2C68
        2C69\t2C6A
        2C6B\t2C6C
        2C6D\t251
        2C6E\t271
        2C6F\t250
        2C70\t252
        2C72\t2C73
        2C75\t2C76
        2C7E\t23F
        2C7F\t240
        2C80\t2C81
        2C82\t2C83
        2C84\t2C85
        2C86\t2C87
        2C88\t2C89
        2C8A\t2C8B
        2C8C\t2C8D
        2C8E\t2C8F
        2C90\t2C91
        2C92\t2C93
        2C94\t2C95
        2C96\t2C97
        2C98\t2C99
        2C9A\t2C9B
        2C9C\t2C9D
        2C9E\t2C9F
        2CA0\t2CA1
        2CA2\t2CA3
        2CA4\t2CA5
        2CA6\t2CA7
        2CA8\t2CA9
        2CAA\t2CAB
        2CAC\t2CAD
        2CAE\t2CAF
        2CB0\t2CB1
        2CB2\t2CB3
        2CB4\t2CB5
        2CB6\t2CB7
        2CB8\t2CB9
        2CBA\t2CBB
        2CBC\t2CBD
        2CBE\t2CBF
        2CC0\t2CC1
        2CC2\t2CC3
        2CC4\t2CC5
        2CC6\t2CC7
        2CC8\t2CC9
        2CCA\t2CCB
        2CCC\t2CCD
        2CCE\t2CCF
        2CD0\t2CD1
        2CD2\t2CD3
        2CD4\t2CD5
        2CD6\t2CD7
        2CD8\t2CD9
        2CDA\t2CDB
        2CDC\t2CDD
        2CDE\t2CDF
        2CE0\t2CE1
        2CE2\t2CE3
        2CEB\t2CEC
        2CED\t2CEE
        2CF2\t2CF3
        A640\tA641
        A642\tA643
        A644\tA645
        A646\tA647
        A648\tA649
        A64A\tA64B
        A64C\tA64D
        A64E\tA64F
        A650\tA651
        A652\tA653
        A654\tA655
        A656\tA657
        A658\tA659
        A65A\tA65B
        A65C\tA65D
        A65E\tA65F
        A660\tA661
        A662\tA663
        A664\tA665
        A666\tA667
        A668\tA669
        A66A\tA66B
        A66C\tA66D
        A680\tA681
        A682\tA683
        A684\tA685
        A686\tA687
        A688\tA689
        A68A\tA68B
        A68C\tA68D
        A68E\tA68F
        A690\tA691
        A692\tA693
        A694\tA695
        A696\tA697
        A698\tA699
        A69A\tA69B
        A722\tA723
        A724\tA725
        A726\tA727
        A728\tA729
        A72A\tA72B
        A72C\tA72D
        A72E\tA72F
        A732\tA733
        A734\tA735
        A736\tA737
        A738\tA739
        A73A\tA73B
        A73C\tA73D
        A73E\tA73F
        A740\tA741
        A742\tA743
        A744\tA745
        A746\tA747
        A748\tA749
        A74A\tA74B
        A74C\tA74D
        A74E\tA74F
        A750\tA751
        A752\tA753
        A754\tA755
        A756\tA757
        A758\tA759
        A75A\tA75B
        A75C\tA75D
        A75E\tA75F
        A760\tA761
        A762\tA763
        A764\tA765
        A766\tA767
        A768\tA769
        A76A\tA76B
        A76C\tA76D
        A76E\tA76F
        A779\tA77A
        A77B\tA77C
        A77D\t1D79
        A77E\tA77F
        A780\tA781
        A782\tA783
        A784\tA785
        A786\tA787
        A78B\tA78C
        A78D\t265
        A790\tA791
        A792\tA793
        A796\tA797
        A798\tA799
        A79A\tA79B
        A79C\tA79D
        A79E\tA79F
        A7A0\tA7A1
        A7A2\tA7A3
        A7A4\tA7A5
        A7A6\tA7A7
        A7A8\tA7A9
        A7AA\t266
        A7AB\t25C
        A7AC\t261
        A7AD\t26C
        A7AE\t26A
        A7B0\t29E
        A7B1\t287
        A7B2\t29D
        A7B3\tAB53
        A7B4\tA7B5
        A7B6\tA7B7
        A7B8\tA7B9
        A7BA\tA7BB
        A7BC\tA7BD
        A7BE\tA7BF
        A7C0\tA7C1
        A7C2\tA7C3
        A7C4\tA794
        A7C5\t282
        A7C6\t1D8E
        A7C7\tA7C8
        A7C9\tA7CA
        A7D0\tA7D1
        A7D6\tA7D7
        A7D8\tA7D9
        A7F5\tA7F6
        AB70\t13A0
        AB71\t13A1
        AB72\t13A2
        AB73\t13A3
        AB74\t13A4
        AB75\t13A5
        AB76\t13A6
        AB77\t13A7
        AB78\t13A8
        AB79\t13A9
        AB7A\t13AA
        AB7B\t13AB
        AB7C\t13AC
        AB7D\t13AD
        AB7E\t13AE
        AB7F\t13AF
        AB80\t13B0
        AB81\t13B1
        AB82\t13B2
        AB83\t13B3
        AB84\t13B4
        AB85\t13B5
        AB86\t13B6
        AB87\t13B7
        AB88\t13B8
        AB89\t13B9
        AB8A\t13BA
        AB8B\t13BB
        AB8C\t13BC
        AB8D\t13BD
        AB8E\t13BE
        AB8F\t13BF
        AB90\t13C0
        AB91\t13C1
        AB92\t13C2
        AB93\t13C3
        AB94\t13C4
        AB95\t13C5
        AB96\t13C6
        AB97\t13C7
        AB98\t13C8
        AB99\t13C9
        AB9A\t13CA
        AB9B\t13CB
        AB9C\t13CC
        AB9D\t13CD
        AB9E\t13CE
        AB9F\t13CF
        ABA0\t13D0
        ABA1\t13D1
        ABA2\t13D2
        ABA3\t13D3
        ABA4\t13D4
        ABA5\t13D5
        ABA6\t13D6
        ABA7\t13D7
        ABA8\t13D8
        ABA9\t13D9
        ABAA\t13DA
        ABAB\t13DB
        ABAC\t13DC
        ABAD\t13DD
        ABAE\t13DE
        ABAF\t13DF
        ABB0\t13E0
        ABB1\t13E1
        ABB2\t13E2
        ABB3\t13E3
        ABB4\t13E4
        ABB5\t13E5
        ABB6\t13E6
        ABB7\t13E7
        ABB8\t13E8
        ABB9\t13E9
        ABBA\t13EA
        ABBB\t13EB
        ABBC\t13EC
        ABBD\t13ED
        ABBE\t13EE
        ABBF\t13EF
        FB00\t66 66
        FB01\t66 69
        FB02\t66 6C
        FB03\t66 66 69
        FB04\t66 66 6C
        FB05\t73 74
        FB06\t73 74
        FB13\t574 576
        FB14\t574 565
        FB15\t574 56B
        FB16\t57E 576
        FB17\t574 56D
        FF21\tFF41
        FF22\tFF42
        FF23\tFF43
        FF24\tFF44
        FF25\tFF45
        FF26\tFF46
        FF27\tFF47
        FF28\tFF48
        FF29\tFF49
        FF2A\tFF4A
        FF2B\tFF4B
        FF2C\tFF4C
        FF2D\tFF4D
        FF2E\tFF4E
        FF2F\tFF4F
        FF30\tFF50
        FF31\tFF51
        FF32\tFF52
        FF33\tFF53
        FF34\tFF54
        FF35\tFF55
        FF36\tFF56
        FF37\tFF57
        FF38\tFF58
        FF39\tFF59
        FF3A\tFF5A
        10400\t10428
        10401\t10429
        10402\t1042A
        10403\t1042B
        10404\t1042C
        10405\t1042D
        10406\t1042E
        10407\t1042F
        10408\t10430
        10409\t10431
        1040A\t10432
        1040B\t10433
        1040C\t10434
        1040D\t10435
        1040E\t10436
        1040F\t10437
        10410\t10438
        10411\t10439
        10412\t1043A
        10413\t1043B
        10414\t1043C
        10415\t1043D
        10416\t1043E
        10417\t1043F
        10418\t10440
        10419\t10441
        1041A\t10442
        1041B\t10443
        1041C\t10444
        1041D\t10445
        1041E\t10446
        1041F\t10447
        10420\t10448
        10421\t10449
        10422\t1044A
        10423\t1044B
        10424\t1044C
        10425\t1044D
        10426\t1044E
        10427\t1044F
        104B0\t104D8
        104B1\t104D9
        104B2\t104DA
        104B3\t104DB
        104B4\t104DC
        104B5\t104DD
        104B6\t104DE
        104B7\t104DF
        104B8\t104E0
        104B9\t104E1
        104BA\t104E2
        104BB\t104E3
        104BC\t104E4
        104BD\t104E5
        104BE\t104E6
        104BF\t104E7
        104C0\t104E8
        104C1\t104E9
        104C2\t104EA
        104C3\t104EB
        104C4\t104EC
        104C5\t104ED
        104C6\t104EE
        104C7\t104EF
        104C8\t104F0
        104C9\t104F1
        104CA\t104F2
        104CB\t104F3
        104CC\t104F4
        104CD\t104F5
        104CE\t104F6
        104CF\t104F7
        104D0\t104F8
        104D1\t104F9
        104D2\t104FA
        104D3\t104FB
        10570\t10597
        10571\t10598
        10572\t10599
        10573\t1059A
        10574\t1059B
        10575\t1059C
        10576\t1059D
        10577\t1059E
        10578\t1059F
        10579\t105A0
        1057A\t105A1
        1057C\t105A3
        1057D\t105A4
        1057E\t105A5
        1057F\t105A6
        10580\t105A7
        10581\t105A8
        10582\t105A9
        10583\t105AA
        10584\t105AB
        10585\t105AC
        10586\t105AD
        10587\t105AE
        10588\t105AF
        10589\t105B0
        1058A\t105B1
        1058C\t105B3
        1058D\t105B4
        1058E\t105B5
        1058F\t105B6
        10590\t105B7
        10591\t105B8
        10592\t105B9
        10594\t105BB
        10595\t105BC
        10C80\t10CC0
        10C81\t10CC1
        10C82\t10CC2
        10C83\t10CC3
        10C84\t10CC4
        10C85\t10CC5
        10C86\t10CC6
        10C87\t10CC7
        10C88\t10CC8
        10C89\t10CC9
        10C8A\t10CCA
        10C8B\t10CCB
        10C8C\t10CCC
        10C8D\t10CCD
        10C8E\t10CCE
        10C8F\t10CCF
        10C90\t10CD0
        10C91\t10CD1
        10C92\t10CD2
        10C93\t10CD3
        10C94\t10CD4
        10C95\t10CD5
        10C96\t10CD6
        10C97\t10CD7
        10C98\t10CD8
        10C99\t10CD9
        10C9A\t10CDA
        10C9B\t10CDB
        10C9C\t10CDC
        10C9D\t10CDD
        10C9E\t10CDE
        10C9F\t10CDF
        10CA0\t10CE0
        10CA1\t10CE1
        10CA2\t10CE2
        10CA3\t10CE3
        10CA4\t10CE4
        10CA5\t10CE5
        10CA6\t10CE6
        10CA7\t10CE7
        10CA8\t10CE8
        10CA9\t10CE9
        10CAA\t10CEA
        10CAB\t10CEB
        10CAC\t10CEC
        10CAD\t10CED
        10CAE\t10CEE
        10CAF\t10CEF
        10CB0\t10CF0
        10CB1\t10CF1
        10CB2\t10CF2
        118A0\t118C0
        118A1\t118C1
        118A2\t118C2
        118A3\t118C3
        118A4\t118C4
        118A5\t118C5
        118A6\t118C6
        118A7\t118C7
        118A8\t118C8
        118A9\t118C9
        118AA\t118CA
        118AB\t118CB
        118AC\t118CC
        118AD\t118CD
        118AE\t118CE
        118AF\t118CF
        118B0\t118D0
        118B1\t118D1
        118B2\t118D2
        118B3\t118D3
        118B4\t118D4
        118B5\t118D5
        118B6\t118D6
        118B7\t118D7
        118B8\t118D8
        118B9\t118D9
        118BA\t118DA
        118BB\t118DB
        118BC\t118DC
        118BD\t118DD
        118BE\t118DE
        118BF\t118DF
        16E40\t16E60
        16E41\t16E61
        16E42\t16E62
        16E43\t16E63
        16E44\t16E64
        16E45\t16E65
        16E46\t16E66
        16E47\t16E67
        16E48\t16E68
        16E49\t16E69
        16E4A\t16E6A
        16E4B\t16E6B
        16E4C\t16E6C
        16E4D\t16E6D
        16E4E\t16E6E
        16E4F\t16E6F
        16E50\t16E70
        16E51\t16E71
        16E52\t16E72
        16E53\t16E73
        16E54\t16E74
        16E55\t16E75
        16E56\t16E76
        16E57\t16E77
        16E58\t16E78
        16E59\t16E79
        16E5A\t16E7A
        16E5B\t16E7B
        16E5C\t16E7C
        16E5D\t16E7D
        16E5E\t16E7E
        16E5F\t16E7F
        1E900\t1E922
        1E901\t1E923
        1E902\t1E924
        1E903\t1E925
        1E904\t1E926
        1E905\t1E927
        1E906\t1E928
        1E907\t1E929
        1E908\t1E92A
        1E909\t1E92B
        1E90A\t1E92C
        1E90B\t1E92D
        1E90C\t1E92E
        1E90D\t1E92F
        1E90E\t1E930
        1E90F\t1E931
        1E910\t1E932
        1E911\t1E933
        1E912\t1E934
        1E913\t1E935
        1E914\t1E936
        1E915\t1E937
        1E916\t1E938
        1E917\t1E939
        1E918\t1E93A
        1E919\t1E93B
        1E91A\t1E93C
        1E91B\t1E93D
        1E91C\t1E93E
        1E91D\t1E93F
        1E91E\t1E940
        1E91F\t1E941
        1E920\t1E942
        1E921\t1E943
        """
}
