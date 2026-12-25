package com.ribbon;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.media.midi.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.IOException;

public class MainActivity extends Activity {
    private MidiManager midi;
    private MidiDevice device;
    private MidiInputPort port;
    private TextView status;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private View second;
    private int channel = 0, range = 2, last = 8192;
    private boolean opening, editing, expression;
    private final byte[][] offs = new byte[8][];
    private final Button[] pads = new Button[8];
    private static final String[] TYPES = {"Hợp âm", "Nốt", "CC", "Program", "SysEx"};
    private static final String[] HINTS = {"C, Am, G7, F#m7, Bbmaj7, Dsus4", "Số nốt 0-127, vd 36",
            "Số CC và giá trị, vd 64 127", "MSB LSB Program(0-127), vd 0 0 5", "Hex, vd F0 ... F7"};
    private static final String[] DEFAULTS = {"C", "Dm", "Em", "F", "G", "Am", "Bb", "G7"};

    private final MidiManager.DeviceCallback callback = new MidiManager.DeviceCallback() {
        @Override public void onDeviceAdded(MidiDeviceInfo info) { connect(info); }
        @Override public void onDeviceRemoved(MidiDeviceInfo info) {
            if (device != null && device.getInfo().getId() == info.getId()) close();
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(60, 20, 60, 30);
        LinearLayout bar = new LinearLayout(this);
        final Button ch = new Button(this), rg = new Button(this);
        ch.setText("Kênh 1");
        rg.setText("Range ±2");
        ch.setOnClickListener(v -> {
            bend(8192);
            channel = (channel + 1) % 16;
            ch.setText("Kênh " + (channel + 1));
            sendRange();
        });
        rg.setOnClickListener(v -> {
            range = range == 2 ? 12 : range == 12 ? 1 : 2;
            rg.setText("Range ±" + range);
            sendRange();
        });
        status = new TextView(this);
        status.setText("Chưa kết nối đàn");
        status.setPadding(30, 0, 0, 0);
        bar.addView(ch);
        bar.addView(rg);
        bar.addView(status);
        final Button add = new Button(this), mode = new Button(this);
        add.setText("＋");
        add.setOnClickListener(v -> {
            editing = !editing;
            add.setText(editing ? "Chọn pad…" : "＋");
        });
        mode.setText("Dải 2: Mod");
        mode.setOnClickListener(v -> {
            expression = !expression;
            mode.setText(expression ? "Dải 2: Expression" : "Dải 2: Mod");
            second.invalidate();
        });
        bar.addView(mode, 2);
        bar.addView(add, 3);
        root.addView(bar);
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int k = 0; k < 4; k++) {
                final int i = r * 4 + k;
                Button pad = new Button(this);
                pad.setAllCaps(false);
                pad.setTextSize(20);
                pad.setText(load(i)[2]);
                pad.setOnTouchListener((v, e) -> {
                    int a = e.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        if (editing) {
                            editing = false;
                            add.setText("＋");
                            edit(i);
                        } else {
                            v.setPressed(true);
                            press(i);
                        }
                    } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        v.setPressed(false);
                        release(i);
                    }
                    return true;
                });
                pads[i] = pad;
                row.addView(pad, new LinearLayout.LayoutParams(0, -1, 1));
            }
            root.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        second = new Ribbon(this, false);
        root.addView(second, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1.3f);
        lp.topMargin = 16;
        root.addView(new Ribbon(this, true), lp);
        setContentView(root);

        midi = (MidiManager) getSystemService(Context.MIDI_SERVICE);
        midi.registerDeviceCallback(callback, handler);
        for (MidiDeviceInfo info : midi.getDevices()) connect(info);
    }

    private void connect(MidiDeviceInfo info) {
        // inputPort của thiết bị = đường gửi từ điện thoại vào đàn
        if (opening || port != null || info.getInputPortCount() == 0) return;
        opening = true;
        midi.openDevice(info, d -> {
            opening = false;
            if (d == null) return;
            port = d.openInputPort(0); // cổng 0 = USB1
            if (port == null) return;
            device = d;
            status.setText("Đã kết nối: " + info.getProperties().getString(MidiDeviceInfo.PROPERTY_NAME));
            sendRange();
        }, handler);
    }

    private String[] load(int i) { // loại, kênh, tên, giá trị
        return getSharedPreferences("pads", 0)
                .getString("p" + i, "0\t1\t" + DEFAULTS[i] + "\t" + DEFAULTS[i]).split("\t", -1);
    }

    private static int num(String s) {
        int n = Integer.parseInt(s);
        if (n < 0 || n > 127) throw new IllegalArgumentException();
        return n;
    }

    // Trả về {dữ liệu khi nhấn, dữ liệu khi nhả}
    private static byte[][] build(int type, int ch, String value) {
        String[] t = value.trim().split("\\s+");
        int c = ch - 1;
        if (c < 0 || c > 15) throw new IllegalArgumentException();
        if (type == 0) {
            String v = value.trim();
            int root = new int[]{9, 11, 0, 2, 4, 5, 7}["ABCDEFG".indexOf(v.charAt(0))];
            int p = 1;
            if (v.length() > 1 && (v.charAt(1) == '#' || v.charAt(1) == 'b')) {
                root = (root + (v.charAt(1) == '#' ? 1 : 11)) % 12;
                p = 2;
            }
            String[] names = {"", "m", "7", "m7", "maj7", "sus4", "dim", "aug", "6"};
            int[][] iv = {{0, 4, 7}, {0, 3, 7}, {0, 4, 7, 10}, {0, 3, 7, 10}, {0, 4, 7, 11},
                    {0, 5, 7}, {0, 3, 6}, {0, 4, 8}, {0, 4, 7, 9}};
            int q = java.util.Arrays.asList(names).indexOf(v.substring(p));
            int base = (root <= 5 ? 36 : 24) + root; // luôn dưới điểm chia phím F#2
            byte[] on = new byte[iv[q].length * 3], off = new byte[on.length];
            for (int n = 0; n < iv[q].length; n++) {
                on[n * 3] = (byte) (0x90 | c);
                off[n * 3] = (byte) (0x80 | c);
                on[n * 3 + 1] = off[n * 3 + 1] = (byte) (base + iv[q][n]);
                on[n * 3 + 2] = 100;
            }
            return new byte[][]{on, off};
        }
        if (type == 1) {
            byte n = (byte) num(t[0]);
            return new byte[][]{{(byte) (0x90 | c), n, 100}, {(byte) (0x80 | c), n, 0}};
        }
        if (type == 2) {
            byte s = (byte) (0xB0 | c), n = (byte) num(t[0]);
            return new byte[][]{{s, n, (byte) num(t[1])}, {s, n, 0}};
        }
        if (type == 3) {
            byte s = (byte) (0xB0 | c);
            return new byte[][]{{s, 0, (byte) num(t[0]), s, 32, (byte) num(t[1]),
                    (byte) (0xC0 | c), (byte) num(t[2])}, null};
        }
        byte[] x = new byte[t.length];
        for (int n = 0; n < t.length; n++) x[n] = (byte) Integer.parseInt(t[n], 16);
        if ((x[0] & 255) != 0xF0 || (x[x.length - 1] & 255) != 0xF7) throw new IllegalArgumentException();
        return new byte[][]{x, null};
    }

    private void write(byte[] data) {
        if (port == null || data == null) return;
        try {
            port.send(data, 0, data.length);
        } catch (IOException e) {
            close();
        }
    }

    private void press(int i) {
        String[] d = load(i);
        byte[][] m = build(Integer.parseInt(d[0]), Integer.parseInt(d[1]), d[3]);
        write(m[0]);
        offs[i] = m[1];
    }

    private void release(int i) {
        write(offs[i]);
        offs[i] = null;
    }

    private EditText field(LinearLayout box, String label, String text) {
        TextView l = new TextView(this);
        l.setText(label);
        box.addView(l);
        EditText e = new EditText(this);
        e.setSingleLine();
        e.setText(text);
        box.addView(e);
        return e;
    }

    private void edit(final int i) {
        String[] d = load(i);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 10, 40, 10);
        Spinner type = new Spinner(this);
        type.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, TYPES));
        type.setSelection(Integer.parseInt(d[0]));
        box.addView(type);
        EditText name = field(box, "Tên pad", d[2]);
        EditText value = field(box, "Giá trị", d[3]);
        EditText ch = field(box, "Kênh 1-16", d[1]);
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> a, android.view.View v, int pos, long id) { value.setHint(HINTS[pos]); }
            public void onNothingSelected(AdapterView<?> a) { }
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this).setTitle("Gán pad " + (i + 1)).setView(scroll)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Lưu", (dialog, w) -> {
                    try {
                        int t = type.getSelectedItemPosition();
                        String v = value.getText().toString().trim();
                        int c = Integer.parseInt(ch.getText().toString().trim());
                        build(t, c, v);
                        String n = name.getText().toString().replace('\t', ' ');
                        getSharedPreferences("pads", 0).edit()
                                .putString("p" + i, t + "\t" + c + "\t" + n + "\t" + v.replace('\t', ' ')).apply();
                        pads[i].setText(n);
                    } catch (RuntimeException ex) {
                        Toast.makeText(this, "Giá trị không hợp lệ, chưa lưu", Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private void send(int status1, int d1, int d2) {
        if (port == null) return;
        try {
            port.send(new byte[]{(byte) (status1 | channel), (byte) d1, (byte) d2}, 0, 3);
        } catch (IOException e) {
            close();
        }
    }

    private void sendRange() { // RPN 0: độ rộng pitch bend
        send(0xB0, 101, 0); send(0xB0, 100, 0);
        send(0xB0, 6, range); send(0xB0, 38, 0);
        send(0xB0, 101, 127); send(0xB0, 100, 127);
    }

    private void bend(int value) {
        if (value == last) return;
        last = value;
        send(0xE0, value & 127, value >> 7);
    }

    private void close() {
        try { if (device != null) device.close(); } catch (IOException ignored) { }
        device = null;
        port = null;
        status.setText("Chưa kết nối đàn");
    }

    @Override protected void onPause() {
        bend(8192);
        for (int i = 0; i < 8; i++) release(i);
        super.onPause();
    }

    @Override protected void onDestroy() {
        midi.unregisterDeviceCallback(callback);
        close();
        super.onDestroy();
    }

    // pitch: quét từ tâm, nhả về giữa. Dải 2: theo vị trí ngón tay, giữ nguyên khi nhả
    private class Ribbon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean pitch;
        private float offset;
        private int finger = -1, mod = 0, expr = 127;

        Ribbon(Context c, boolean pitch) {
            super(c);
            this.pitch = pitch;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                // pitch bend chỉ nhận khi bắt đầu ở vùng giữa
                if (pitch && Math.abs(e.getX() - getWidth() / 2f) > getWidth() * 0.15f) return true;
                finger = e.getPointerId(0);
                move(e.getX());
            } else if (a == MotionEvent.ACTION_MOVE) {
                int i = e.findPointerIndex(finger);
                if (i >= 0) move(e.getX(i));
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL
                    || (a == MotionEvent.ACTION_POINTER_UP && e.getPointerId(e.getActionIndex()) == finger)) {
                finger = -1;
                if (pitch) move(getWidth() / 2f);
            }
            return true;
        }

        private void move(float x) {
            float w = getWidth();
            if (pitch) {
                offset = Math.max(-1, Math.min(1, (x - w / 2) / (w * 0.45f)));
                bend(Math.min(16383, 8192 + Math.round(offset * 8192)));
            } else {
                int v = Math.round(Math.max(0, Math.min(1, x / w)) * 127);
                if (expression) expr = v; else mod = v;
                MainActivity.this.send(0xB0, expression ? 11 : 1, v);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), mid = w / 2;
            p.setColor(0xFF222831);
            c.drawRoundRect(0, 0, w, h, 30, 30, p);
            float from = pitch ? mid : 0;
            float x = pitch ? mid + offset * (mid - 8) : (expression ? expr : mod) / 127f * w;
            p.setColor(pitch ? 0xFF00ADB5 : 0xFFF08A5D);
            c.drawRect(Math.min(from, x), 0, Math.max(from, x), h, p);
            p.setColor(Color.WHITE);
            c.drawRect(x - 6, 0, x + 6, h, p);
            p.setTextSize(32);
            c.drawText(pitch ? "PITCH" : expression ? "EXPRESSION" : "MOD", 20, 40, p);
        }
    }
}
