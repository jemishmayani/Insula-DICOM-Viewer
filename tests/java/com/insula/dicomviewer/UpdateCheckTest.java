/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;
public class UpdateCheckTest { public static void main(String[] a) throws Exception {
  int f=0;
  String[][] cmp={{"v1.6.0","1.5.1","1"},{"v1.6.0","1.6.0","0"},{"1.5.1","v1.6.0","-1"},{"v1.10.0","1.9.9","1"},{"v2.0","1.99.99","1"},{"v1.6.0-beta","1.6.0","0"}};
  for(String[] t:cmp){ int r=Integer.signum(Updates.compare(t[0],t[1])); boolean ok=r==Integer.parseInt(t[2]); if(!ok) f++; System.out.println((ok?"PASS":"FAIL")+" compare "+t[0]+" vs "+t[1]+" = "+r); }
  String json="{\"tag_name\":\"v1.6.0\",\"name\":\"Insula DICOM Viewer 1.6.0\",\"body\":\"Notes\",\"html_url\":\"https://github.com/x/releases/tag/v1.6.0\",\"assets\":[{\"name\":\"notes.txt\",\"browser_download_url\":\"u1\",\"size\":5},{\"name\":\"InsulaDICOMViewer-v1.6.0.apk\",\"browser_download_url\":\"https://github.com/x/InsulaDICOMViewer-v1.6.0.apk\",\"size\":460000}]}";
  Updates.Release r=Updates.parse(json);
  boolean ok=r.tag.equals("v1.6.0") && r.apkUrl.endsWith(".apk") && r.apkSize==460000; if(!ok) f++;
  System.out.println((ok?"PASS":"FAIL")+" parse picks the APK asset: "+r.apkUrl+" "+r.apkSize);
  Updates.Release none=Updates.parse("{\"tag_name\":\"v1.6.0\",\"assets\":[]}"); ok=none.apkUrl==null && none.pageUrl.equals(Updates.RELEASES_URL); if(!ok) f++;
  System.out.println((ok?"PASS":"FAIL")+" release without APK falls back to the releases page");
  f+=Verify.run();
  System.out.println(f==0?"ALL PASSED":f+" FAILED");
  if (f > 0) System.exit(1);
}}

/** Download verification: the updater keeps and installs a file only when the release's checksum (signed, once a key is pinned) matches. */
class Verify {
  static final String BASE="https://github.com/"+Updates.REPO+"/releases/download/v1.6.0/";
  static final String APK="InsulaDICOMViewer-v1.6.0.apk";
  static final byte[] BODY="abc123".getBytes();
  static final String GOOD="6ca13d52ca70c883e0f0bb101e425a89e8624de51db2d2392593af6a84118090";   // sha256("abc123")
  static final String BAD="0000000000000000000000000000000000000000000000000000000000000000";
  // A throwaway test key and an openssl-made signature of "GOOD  APK\n" (openssl dgst -sha256 -sign), to prove the
  // app reads signatures exactly as the release workflow writes them. Not Insula's release key.
  static final String OPENSSL_PUB="3059301306072a8648ce3d020106082a8648ce3d030107034200049fa0e1ad08938f249ef69592a9228ed245d172385482e8c61d50a557decffa0d78a635c4a1b9bdeb7d9c5424de5255fefd511bd91e933cb63574e9a5fe4c1214";
  static final String OPENSSL_SIG="3045022100b23d46f08d5b7b013f41248c5fc5a27599cd7c097c4670e5235d957dbc28e2d60220060f6ce0f91cb0d0dff83aac3d66e859e1f536f04bc12a0edc4d306cb3003a5a";
  static final String[] NONE={};
  static int f;

  /** A fake GitHub: serves the files in the map, and records what was asked for. */
  static final class Fake implements Updates.Source {
    final java.util.Map<String,byte[]> files=new java.util.HashMap<>(); final java.util.List<String> asked=new java.util.ArrayList<>();
    Fake put(String name, byte[] b){ files.put(BASE+name,b); return this; }
    Fake put(String name, String s){ return put(name,s.getBytes()); }
    public java.io.InputStream open(String url) throws Exception { asked.add(url); byte[] b=files.get(url); if(b==null) throw new Exception("HTTP 404"); return new java.io.ByteArrayInputStream(b); }
  }

  static Updates.Release release(Fake net, String... names){
    Updates.Release r=new Updates.Release(); r.tag="v1.6.0";
    for(String n:names){ Updates.Asset a=new Updates.Asset(); a.name=n; a.url=BASE+n; byte[] b=net.files.get(BASE+n); a.size=b==null?0:b.length; r.assets.add(a); }
    return r;
  }

  /** Runs one download; returns the error message, or null when the file was kept. Checks nothing is left behind on failure. */
  static String get(Updates.Release r, Fake net, String[] keys, java.io.File to) throws Exception {
    to.delete(); new java.io.File(to.getPath()+".part").delete();
    try { Updates.download(r, Updates.named(r, APK), to, null, null, net, keys); return null; }
    catch(Exception e){
      if(to.exists()||new java.io.File(to.getPath()+".part").exists()){ f++; System.out.println("FAIL a refused download left a file behind"); }
      return e.getMessage();
    }
  }

  static void check(String what, boolean ok){ if(!ok) f++; System.out.println((ok?"PASS ":"FAIL ")+what); }

  static java.security.KeyPair keys() throws Exception { java.security.KeyPairGenerator g=java.security.KeyPairGenerator.getInstance("EC"); g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1")); return g.generateKeyPair(); }
  static byte[] sign(java.security.KeyPair k, byte[] data) throws Exception { java.security.Signature s=java.security.Signature.getInstance("SHA256withECDSA"); s.initSign(k.getPrivate()); s.update(data); return s.sign(); }

  static int run() throws Exception {
    java.io.File dir=java.nio.file.Files.createTempDirectory("insula-update").toFile(), to=new java.io.File(dir, APK);
    String sums=GOOD+"  "+APK+"\n";

    // Without a pinned key: unsigned SHA256SUMS lists
    Fake net=new Fake().put(APK,BODY);
    String e=get(release(net,APK),net,NONE,to);
    check("missing checksum list: refused before downloading ("+e+")", e!=null && e.contains("doesn't list a checksum") && !net.asked.contains(BASE+APK));

    net=new Fake().put(APK,BODY).put("SHA256SUMS-desktop-ubuntu-22.04.txt",GOOD+"  InsulaDICOMViewer-v1.6.0.jar\n");
    e=get(release(net,APK,"SHA256SUMS-desktop-ubuntu-22.04.txt"),net,NONE,to);
    check("checksum list without this file: refused", e!=null && e.contains("doesn't list a checksum"));

    net=new Fake().put(APK,BODY).put("SHA256SUMS-android.txt",GOOD+"  Old-"+APK+"\n");
    e=get(release(net,APK,"SHA256SUMS-android.txt"),net,NONE,to);
    check("only an exact file name counts (Old-"+APK+" is not "+APK+")", e!=null && e.contains("doesn't list a checksum"));

    net=new Fake().put(APK,BODY).put("SHA256SUMS-android.txt",BAD+"  "+APK+"\n");
    e=get(release(net,APK,"SHA256SUMS-android.txt"),net,NONE,to);
    check("mismatched checksum: refused, nothing kept ("+e+")", e!=null && e.contains("doesn't match"));

    net=new Fake().put(APK,BODY);
    Updates.Release r=release(net,APK,"SHA256SUMS-android.txt");   // listed on the release, but the download fails
    e=get(r,net,NONE,to);
    check("unreadable checksum list: refused ("+e+")", e!=null && e.contains("couldn't read"));

    net=new Fake().put(APK,BODY).put("SHA256SUMS-android.txt",sums).put("SHA256SUMS-extra.txt",BAD+"  "+APK+"\n");
    e=get(release(net,APK,"SHA256SUMS-android.txt","SHA256SUMS-extra.txt"),net,NONE,to);
    check("checksum lists that disagree: refused", e!=null && e.contains("disagree"));

    net=new Fake().put(APK,BODY).put("SHA256SUMS-android.txt",sums);
    e=get(release(net,APK,"SHA256SUMS-android.txt"),net,NONE,to);
    check("valid checksum: file kept", e==null && to.isFile() && java.util.Arrays.equals(java.nio.file.Files.readAllBytes(to.toPath()),BODY));

    net=new Fake().put(APK,BODY).put("SHA256SUMS-android.txt",GOOD+" *"+APK+"\r\n");
    e=get(release(net,APK,"SHA256SUMS-android.txt"),net,NONE,to);
    check("binary-mode line (hash *name) and Windows line ends are read", e==null);

    net=new Fake().put(APK,BODY).put("SHA256SUMS-android.txt",sums);
    r=release(net,APK,"SHA256SUMS-android.txt"); r.assets.get(0).url="https://example.com/"+APK;
    e=get(r,net,NONE,to);
    check("download link outside Insula's releases: refused, not fetched", e!=null && e.contains("doesn't point") && net.asked.isEmpty());

    check("redirects: GitHub's download host allowed", Updates.allowedUrl("https://objects.githubusercontent.com/x/y"));
    check("redirects: plain http refused", !Updates.allowedUrl("http://github.com/"+Updates.REPO+"/releases/download/v1/x"));
    check("redirects: other hosts refused", !Updates.allowedUrl("https://github.com.example.com/x") && !Updates.allowedUrl("https://example.com/x"));

    // With a pinned key: only a signed SHA256SUMS.txt counts
    java.security.KeyPair k=keys(), other=keys();
    String[] pinned={Updates.hex(k.getPublic().getEncoded())};
    String plain=sums;
    sums="# Insula version 1.6.0\n"+plain;   // signed lists name their version

    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",sums).put("SHA256SUMS.txt.sig",sign(k,sums.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,pinned,to);
    check("signed list, valid signature and checksum: file kept", e==null && to.isFile());

    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",sums).put("SHA256SUMS-android.txt",sums);
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS-android.txt"),net,pinned,to);
    check("signature missing: refused, unsigned lists ignored ("+e+")", e!=null && e.contains("isn't signed") && !net.asked.contains(BASE+APK));

    String forged=BAD.replace('0','1')+"  "+APK+"\n";
    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",forged).put("SHA256SUMS.txt.sig",sign(k,sums.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,pinned,to);
    check("list changed after signing: refused ("+e+")", e!=null && e.contains("didn't check out"));

    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",sums).put("SHA256SUMS.txt.sig",sign(other,sums.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,pinned,to);
    check("signed with a key that isn't pinned: refused", e!=null && e.contains("didn't check out"));

    String bad="# Insula version 1.6.0\n"+BAD+"  "+APK+"\n";
    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",bad).put("SHA256SUMS.txt.sig",sign(k,bad.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,pinned,to);
    check("validly signed list, but the file doesn't match it: refused", e!=null && e.contains("doesn't match"));

    String[] rotated={Updates.hex(other.getPublic().getEncoded()), pinned[0]};
    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",sums).put("SHA256SUMS.txt.sig",sign(k,sums.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,rotated,to);
    check("any one of several pinned keys may sign (key rotation)", e==null);

    String unversioned=plain;
    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",unversioned).put("SHA256SUMS.txt.sig",sign(k,unversioned.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,pinned,to);
    check("signed list without its version: refused ("+e+")", e!=null && e.contains("which version"));

    String older="# Insula version 1.5.0\n"+plain;
    net=new Fake().put(APK,BODY).put("SHA256SUMS.txt",older).put("SHA256SUMS.txt.sig",sign(k,older.getBytes()));
    e=get(release(net,APK,"SHA256SUMS.txt","SHA256SUMS.txt.sig"),net,pinned,to);
    check("older release put up again under a newer tag: refused ("+e+")", e!=null && e.contains("for version 1.5.0"));

    check("signature made by openssl verifies", Updates.verify(plain.getBytes(), Updates.unhex(OPENSSL_SIG), new String[]{OPENSSL_PUB}));
    check("openssl signature rejects a changed list", !Updates.verify((BAD+"  "+APK+"\n").getBytes(), Updates.unhex(OPENSSL_SIG), new String[]{OPENSSL_PUB}));

    to.delete(); dir.delete();
    return f;
  }
}
