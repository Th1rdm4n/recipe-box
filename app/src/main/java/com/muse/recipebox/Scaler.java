package com.muse.recipebox;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Scales leading quantities in ingredient lines: 2, 1.5, 1/2, 1 1/2, ½, 1½, ranges 2-3. */
public class Scaler {
    private static final String UNI = "½¼¾⅓⅔⅛⅜⅝⅞";
    private static final double[] UNIV = {0.5, 0.25, 0.75, 1.0/3, 2.0/3, 0.125, 0.375, 0.625, 0.875};

    public static String scale(String line, double factor) {
        if (factor == 1.0 || line == null) return line;
        String s = line.trim();
        // range: 2-3 or 2 to 3 at start
        Matcher rm = Pattern.compile("^(\\d+(?:\\.\\d+)?)\\s*(?:-|–|to)\\s*(\\d+(?:\\.\\d+)?)(\\s.*)?$").matcher(s);
        if (rm.matches()) {
            double a = Double.parseDouble(rm.group(1)) * factor;
            double b = Double.parseDouble(rm.group(2)) * factor;
            return fmt(a) + "-" + fmt(b) + (rm.group(3) == null ? "" : rm.group(3));
        }
        // mixed number 1 1/2
        Matcher mm = Pattern.compile("^(\\d+)\\s+(\\d+)/(\\d+)(\\s.*)?$").matcher(s);
        if (mm.matches()) {
            double v = Integer.parseInt(mm.group(1)) + (double) Integer.parseInt(mm.group(2)) / Integer.parseInt(mm.group(3));
            return fmt(v * factor) + (mm.group(4) == null ? "" : mm.group(4));
        }
        // fraction 1/2
        Matcher fm = Pattern.compile("^(\\d+)/(\\d+)(\\s.*)?$").matcher(s);
        if (fm.matches()) {
            double v = (double) Integer.parseInt(fm.group(1)) / Integer.parseInt(fm.group(2));
            return fmt(v * factor) + (fm.group(3) == null ? "" : fm.group(3));
        }
        // unicode fraction alone or after integer: ½, 1½, 1 ½
        Matcher um = Pattern.compile("^(\\d+)?\\s*([" + UNI + "])(\\s.*)?$").matcher(s);
        if (um.matches()) {
            double v = (um.group(1) == null ? 0 : Integer.parseInt(um.group(1))) + uniVal(um.group(2).charAt(0));
            return fmt(v * factor) + (um.group(3) == null ? "" : um.group(3));
        }
        // plain number, optionally glued to unit (200g)
        Matcher nm = Pattern.compile("^(\\d+(?:\\.\\d+)?)(.*)$").matcher(s);
        if (nm.matches()) {
            double v = Double.parseDouble(nm.group(1)) * factor;
            return fmt(v) + nm.group(2);
        }
        return line;
    }

    static double uniVal(char c) {
        int i = UNI.indexOf(c);
        return i >= 0 ? UNIV[i] : 0;
    }

    public static String fmt(double v) {
        if (Math.abs(v - Math.round(v)) < 0.01) return String.valueOf(Math.round(v));
        double whole = Math.floor(v);
        double frac = v - whole;
        String[] names = {"⅛","¼","⅓","⅜","½","⅝","⅔","¾","⅞"};
        double[] vals = {0.125, 0.25, 1.0/3, 0.375, 0.5, 0.625, 2.0/3, 0.75, 0.875};
        for (int i = 0; i < vals.length; i++) {
            if (Math.abs(frac - vals[i]) < 0.03) {
                return (whole >= 1 ? (long) whole + " " : "") + names[i];
            }
        }
        String s = String.format(java.util.Locale.US, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
