package com.muse.recipebox;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.GZIPInputStream;

public class Fetcher {
    public static final StringBuilder LOG = new StringBuilder();
    static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36";
    static final String MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 10 Pro XL) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36";

    public static void log(String s) {
        synchronized (LOG) {
            LOG.append(new java.util.Date()).append(" ").append(s).append("\n");
            if (LOG.length() > 60000) LOG.delete(0, LOG.length() - 60000);
        }
    }

    /** Fetches HTML, desktop UA first, mobile fallback on failure/block. Returns "" on failure. */
    public static String fetch(String url) {
        String html = fetchUa(url, DESKTOP_UA);
        if (html.length() < 500) {
            String m = fetchUa(url, MOBILE_UA);
            if (m.length() > html.length()) html = m;
        }
        return html;
    }

    /** Mobile-UA fetch (og: tags on Instagram/Facebook behave better). */
    public static String fetchMobile(String url) { return fetchUa(url, MOBILE_UA); }

    static String fetchUa(String url, String ua) {
        HttpURLConnection c = null;
        try {
            String current = url;
            for (int hop = 0; hop < 6; hop++) {
                c = (HttpURLConnection) new URL(current).openConnection();
                c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                c.setRequestProperty("Accept-Encoding", "gzip");
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                log("GET " + current + " -> " + code);
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) return "";
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code != 200) { c.disconnect(); return ""; }
                InputStream in = c.getInputStream();
                if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 4_000_000) break;
                }
                in.close();
                String charset = "UTF-8";
                String ct = c.getContentType();
                if (ct != null && ct.toLowerCase().contains("charset="))
                    charset = ct.substring(ct.toLowerCase().indexOf("charset=") + 8).trim();
                try { return new String(out.toByteArray(), charset); }
                catch (Exception e) { return new String(out.toByteArray(), "UTF-8"); }
            }
            return "";
        } catch (Exception e) {
            log("fetch error " + url + ": " + e);
            return "";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public static byte[] fetchBytes(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", DESKTOP_UA);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 3_000_000) break;
            }
            in.close();
            return out.toByteArray();
        } catch (Exception e) {
            log("image error " + url + ": " + e);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
