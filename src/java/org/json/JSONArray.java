package org.json;
public class JSONArray {
  public JSONArray() {}
  public JSONArray(String s) {}
  public Object opt(int i) { return null; }
  public int length() { return 0; }
  public JSONObject optJSONObject(int i) { return null; }
  public JSONArray optJSONArray(int i) { return null; }
  public JSONObject getJSONObject(int i) throws Exception { return null; }
  public JSONArray getJSONArray(int i) throws Exception { return null; }
  public String optString(int i) { return ""; }
  public String getString(int i) throws Exception { return ""; }
  public int optInt(int i) { return 0; }
  public int getInt(int i) throws Exception { return 0; }
  public JSONArray put(String v) { return this; }
  public JSONArray put(JSONObject v) { return this; }
  public JSONArray put(int v) { return this; }
  public JSONArray put(long v) { return this; }
  public JSONArray put(boolean v) { return this; }
}
