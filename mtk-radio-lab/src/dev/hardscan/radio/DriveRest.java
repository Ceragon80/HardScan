package dev.hardscan.radio;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

class DriveRest implements UploadQueue.Remote {
    static final String API="https://www.googleapis.com/drive/v3/files";
    static final String UP="https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable";
    static final String FOLDER="application/vnd.google-apps.folder";
    static final Object PAYLOAD=new Object();
    static final int CHUNK=1024*1024;
    final String token;
    final Check check;
    interface Check { void run() throws IOException; }
    DriveRest(String token,Check check){this.token=token;this.check=check;}
    static class Reply {
        int code;
        String range,location;
        JSONObject body=new JSONObject();
    }
    static void valid(String id) throws IOException {
        if(!id.matches("[A-Za-z0-9_-]+")) throw new UploadQueue.Permanent();
    }
    static URL endpoint(String url) throws IOException {
        URL u=new URL(url);
        if(!"https".equals(u.getProtocol()) || !"www.googleapis.com".equals(u.getHost())
                || u.getPort()!=-1 || u.getUserInfo()!=null
                || !(u.getPath().startsWith("/drive/v3/files") || u.getPath().equals("/upload/drive/v3/files")))
            throw new UploadQueue.Permanent();
        return u;
    }
    Reply request(String method,String url,byte[] b,String range,long size) throws Exception {
        check.run();
        HttpURLConnection c=(HttpURLConnection)endpoint(url).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization","Bearer "+token);
            if(size>=0) {
                c.setRequestProperty("X-Upload-Content-Length",Long.toString(size));
                c.setRequestProperty("X-Upload-Content-Type","application/octet-stream");
            }
            if(range!=null) c.setRequestProperty("Content-Range",range);
            if(b!=null) {
                c.setDoOutput(true); c.setFixedLengthStreamingMode(b.length);
                c.setRequestProperty("Content-Type",range==null?"application/json; charset=UTF-8":"application/octet-stream");
                try(OutputStream out=c.getOutputStream()) {
                    for(int i=0;i<b.length;i+=16384) {
                        synchronized(PAYLOAD) {
                            check.run();
                            out.write(b,i,Math.min(16384,b.length-i));
                        }
                    }
                }
            }
            Reply r=new Reply();
            r.code=c.getResponseCode();
            r.range=c.getHeaderField("Range"); r.location=c.getHeaderField("Location");
            if(r.code==401) throw new UploadQueue.Login();
            if(r.code==429 || r.code==408 || r.code>=500) throw new IOException();
            if(r.code>=200 && r.code<300 && r.code!=204) {
                try(InputStream in=c.getInputStream(); ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                    byte[] buf=new byte[8192];
                    for(int n;(n=in.read(buf))!=-1;) {
                        if(bytes.size()+n>1048576) throw new UploadQueue.Permanent();
                        bytes.write(buf,0,n);
                    }
                    if(bytes.size()>0) r.body=new JSONObject(bytes.toString("UTF-8"));
                }
            }
            if(r.code==403) {
                InputStream err=c.getErrorStream();
                if(err!=null) try(InputStream in=err) {
                    byte[] buf=new byte[8192]; int n=in.read(buf);
                    if(n>0 && new String(buf,0,n,"UTF-8").toLowerCase(Locale.ROOT).contains("ratelimitexceeded")) throw new IOException();
                }
            }
            return r;
        } finally {c.disconnect();}
    }
    static JSONObject success(Reply r) throws IOException {
        if(r.code/100!=2) throw new UploadQueue.Permanent();
        return r.body;
    }
    public String allocate() throws Exception {
        String id=success(request("GET",API+"/generateIds?count=1&space=drive",null,null,-1))
                .getJSONArray("ids").getString(0);
        valid(id); return id;
    }
    String folder(String name,boolean create) throws Exception {
        if(create) {
            JSONObject body=new JSONObject().put("mimeType",FOLDER).put("name",name);
            String id=success(request("POST",API,body.toString().getBytes("UTF-8"),null,-1)).getString("id");
            valid(id); return id;
        }
        String q="trashed=false and mimeType='"+FOLDER+"' and name='"+
                name.replace("\\","\\\\").replace("'","\\'")+"'";
        JSONObject result=success(request("GET",API+"?q="+URLEncoder.encode(q,"UTF-8")
                +"&fields=nextPageToken,files(id)&pageSize=2",null,null,-1));
        JSONArray a=result.getJSONArray("files");
        if(a.length()!=1 || result.has("nextPageToken")) return null;
        String id=a.getJSONObject(0).getString("id"); valid(id); return id;
    }
    public boolean confirmed(JSONObject t) throws Exception {
        String id=t.getString("id"); valid(id);
        Reply r=request("GET",API+"/"+id+"?fields=id,size,sha256Checksum,parents,trashed",null,null,-1);
        if(r.code==404) return false;
        JSONObject j=success(r);
        if(!j.has("sha256Checksum")) throw new IOException();
        if(j.optBoolean("trashed") || !id.equals(j.getString("id")) || j.getLong("size")!=t.getLong("bytes")
                || !t.getString("sha").equalsIgnoreCase(j.getString("sha256Checksum"))
                || !t.getString("folder").equals(j.getJSONArray("parents").getString(0)))
            throw new UploadQueue.Permanent();
        return true;
    }
    static long offset(Reply r,long total) throws IOException {
        if(r.code/100==2) return total;
        if(r.code!=308) throw new UploadQueue.Permanent();
        if(r.range==null) return 0;
        if(!r.range.matches("bytes=0-[0-9]{1,16}")) throw new UploadQueue.Permanent();
        long next=1+Long.parseLong(r.range.substring(8));
        if(next>total) throw new UploadQueue.Permanent();
        return next;
    }
    public void send(JSONObject t,File f,UploadQueue.Save save) throws Exception {
        long total=f.length(), pos=0;
        if(t.has("url")) {
            Reply r=request("PUT",t.getString("url"),new byte[0],"bytes */"+total,-1);
            if(r.code==404 || r.code==410) { t.remove("url"); save.now(); }
            else pos=offset(r,total);
        }
        if(!t.has("url")) {
            JSONObject body=new JSONObject().put("name",t.getString("name")).put("id",t.getString("id"))
                    .put("parents",new JSONArray().put(t.getString("folder")));
            Reply r=request("POST",UP,body.toString().getBytes("UTF-8"),null,total);
            if(r.code==409) return; // verify the already-created ID, never allocate a replacement
            success(r);
            if(r.location==null) throw new IOException();
            endpoint(r.location);
            t.put("url",r.location); save.now();
        }
        try(RandomAccessFile in=new RandomAccessFile(f,"r")) {
            while(pos<total) {
                byte[] b=new byte[(int)Math.min(CHUNK,total-pos)];
                in.seek(pos); in.readFully(b);
                Reply r=request("PUT",t.getString("url"),b,"bytes "+pos+"-"+(pos+b.length-1)+"/"+total,-1);
                if(r.code==404 || r.code==410) { t.remove("url"); save.now(); throw new IOException(); }
                long next=offset(r,total);
                if(next<=pos || next>pos+b.length) throw new IOException();
                pos=next;
            }
        }
    }
}
