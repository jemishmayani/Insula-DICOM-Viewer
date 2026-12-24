package com.insula.dicomviewer;
import java.io.*; import java.nio.*; import java.nio.charset.StandardCharsets; import java.util.zip.*; import org.json.*;
public class SpineEvalOld {
    public static void main(String[] a) throws Exception {
        JSONArray out = new JSONArray();
        for (int i = 1; i < a.length; i++) {
            JSONObject c = new JSONObject(); c.put("case", new File(a[i]).getName());
            try {
                JSONObject h = new JSONObject(new String(Library.readFile(new File(a[i] + ".prep.json")), StandardCharsets.UTF_8)).getJSONObject("vol");
                int nx = h.getInt("nx"), ny = h.getInt("ny"), nz = h.getInt("nz"); double s = h.getDouble("s"); JSONArray o = h.getJSONArray("origin");
                Vol3D v = new Vol3D(nx, ny, nz, s, s, s, new double[]{o.getDouble(0), o.getDouble(1), o.getDouble(2)}, true, 300, 800, -1024, 3071);
                byte[] b = new byte[nx * ny * nz * 2]; int at = 0, r; try (InputStream in = new GZIPInputStream(new FileInputStream(a[i] + ".vol.gz"))) { while (at < b.length && (r = in.read(b, at, b.length - at)) > 0) at += r; }
                ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(v.hu);
                Spine.Result q = Spine.label(v, null);
                c.put("uncertain", q.uncertain); c.put("anchor", q.anchor); c.put("note", q.note); c.put("voxel", s);
                JSONArray lv = new JSONArray();
                for (Spine.Level l : q.levels) { JSONObject e = new JSONObject(); e.put("name", l.name); e.put("c", new JSONArray(l.c)); e.put("ribs", l.ribs); lv.put(e); }
                c.put("levels", lv);
            } catch (Exception e) { c.put("error", String.valueOf(e.getMessage())); }
            out.put(c);
        }
        java.nio.file.Files.write(new File(a[0]).toPath(), out.toString(1).getBytes(StandardCharsets.UTF_8));
        System.exit(0);
    }
}
