package org.json;
public class JSONObject {
  public static final Object NULL = new Object();
  public JSONObject() {}
  public JSONObject(String s) throws Exception {}
  public JSONObject optJSONObject(String k) { return null; }
  public JSONArray optJSONArray(String k) { return null; }
  public JSONObject getJSONObject(String k) throws Exception { return null; }
  public JSONArray getJSONArray(String k) throws Exception { return null; }
  public String optString(String k) { return ""; }
  public String optString(String k, String d) { return d; }
  public String getString(String k) throws Exception { return ""; }
  public int optInt(String k) { return 0; }
  public int optInt(String k, int d) { return d; }
  public int getInt(String k) throws Exception { return 0; }
  public long optLong(String k) { return 0; }
  public boolean optBoolean(String k, boolean d) { return d; }
  public boolean has(String k) { return false; }
  public boolean isNull(String k) { return true; }
  public int length() { return 0; }
  public JSONObject put(String k, Object v) { return this; }
  public JSONObject put(String k, boolean v) { return this; }
  public JSONObject put(String k, int v) { return this; }
  public JSONObject put(String k, long v) { return this; }
  public JSONObject put(String k, double v) { return this; }
  public long optLong(String k, long d) { return d; }
}
