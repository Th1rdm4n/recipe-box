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
    static final String FIREFOX_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";
    /** Last HTTP status seen (0 = network error / none). For parse notes + log. */
    public static volatile int lastStatus = 0;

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

    /**
     * Recipe-page fetch with resilience against bot walls (Dotdash Meredith
     * sites — Simply Recipes / Allrecipes / Serious Eats — 403 plain fetches):
     * fuller browser-like headers, desktop -> mobile -> Firefox UA retries,
     * then AMP/print URL variants for known Dotdash domains. Returns the
     * first usable page, or "" if every attempt was blocked/failed.
     * Honest limit: some sites will still block; caller saves link-only.
     */
    public static String fetchRecipePage(String url) {
        String[][] attempts = {
            {url, DESKTOP_UA}, {url, MOBILE_UA}, {url, FIREFOX_UA}
        };
        for (String[] a : attempts) {
            String html = fetchUa(a[0], a[1], "https://www.google.com/");
            if (usable(html)) return html;
            if (!html.isEmpty()) log("fetchRecipePage: unusable/blocked page (" + html.length() + " chars) from " + a[0]);
        }
        for (String variant : variantUrls(url)) {
            String html = fetchUa(variant, MOBILE_UA, url);
            if (usable(html)) { log("fetchRecipePage: variant worked: " + variant); return html; }
            html = fetchUa(variant, DESKTOP_UA, url);
            if (usable(html)) { log("fetchRecipePage: variant worked: " + variant); return html; }
        }
        log("fetchRecipePage: all attempts failed for " + url + " lastStatus=" + lastStatus);
        return "";
    }

    public static boolean usable(String html) {
        if (html == null || html.length() < 500) return false;
        String low = html.toLowerCase();
        if (low.contains("recipeingredient") || low.contains("application/ld+json")) return true;
        String[] blocked = {"access denied", "are you a robot", "captcha",
            "cf-challenge", "enable javascript and cookies", "bot detection",
            "unusual traffic", "verify you are human", "px-captcha"};
        for (String b : blocked) if (low.contains(b)) return false;
        return true;
    }

    /** AMP/print variants for Dotdash Meredith recipe domains. */
    public static java.util.List<String> variantUrls(String url) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        String host = RecipeParser.hostOf(url).toLowerCase();
        String[] dotdash = {"simplyrecipes.com", "allrecipes.com", "seriouseats.com",
            "thespruceeats.com", "eatingwell.com", "foodandwine.com", "bhg.com"};
        boolean known = false;
        for (String d : dotdash) if (host.equals(d) || host.endsWith("." + d)) known = true;
        if (!known) return out;
        String base = url;
        int hash = base.indexOf('#'); if (hash >= 0) base = base.substring(0, hash);
        String sep = base.contains("?") ? "&" : "?";
        addVariant(out, base + sep + "output=1", url);
        String noQuery = base.contains("?") ? base.substring(0, base.indexOf('?')) : base;
        String trimmed = noQuery.endsWith("/") ? noQuery.substring(0, noQuery.length() - 1) : noQuery;
        addVariant(out, trimmed + "/amp", url);
        addVariant(out, base + sep + "outputType=amp", url);
        addVariant(out, base + sep + "print=1", url);
        addVariant(out, trimmed + "?amp=1", url);
        return out;
    }

    static void addVariant(java.util.List<String> out, String v, String original) {
        if (!v.equals(original) && !out.contains(v)) out.add(v);
    }

    static String fetchUa(String url, String ua) { return fetchUa(url, ua, ""); }

    static String fetchUa(String url, String ua, String referer) {
        HttpURLConnection c = null;
        try {
            String current = url;
            for (int hop = 0; hop < 6; hop++) {
                c = (HttpURLConnection) new URL(current).openConnection();
                c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                c.setRequestProperty("Accept-Encoding", "gzip");
                if (referer != null && !referer.isEmpty()) c.setRequestProperty("Referer", referer);
                c.setRequestProperty("Upgrade-Insecure-Requests", "1");
                c.setRequestProperty("Sec-Fetch-Dest", "document");
                c.setRequestProperty("Sec-Fetch-Mode", "navigate");
                c.setRequestProperty("Sec-Fetch-Site", referer != null && referer.contains("google") ? "cross-site" : "same-origin");
                c.setRequestProperty("Sec-Fetch-User", "?1");
                c.setRequestProperty("Cache-Control", "max-age=0");
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                lastStatus = code;
                log("GET " + current + " -> HTTP " + code + " ua=" + (ua.equals(MOBILE_UA) ? "mobile" : ua.equals(FIREFOX_UA) ? "firefox" : "desktop"));
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) return "";
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code != 200) {
                    log("GET " + current + " blocked/failed HTTP " + code
                        + (code == 403 || code == 401 || code == 429 ? " (bot wall?)" : ""));
                    c.disconnect(); return "";
                }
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
            lastStatus = 0;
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
