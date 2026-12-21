package pl.mateusz.helios;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** One part of HA's multipart camera stream. Header space and the compressed frame are bounded independently. */
final class CameraFrames {
    static final int MAX_FRAME=2*1024*1024;
    private static final int MAX_HEADERS=8192;
    private CameraFrames(){}

    static String path(String entity){
        if(entity==null||!entity.matches("camera\\.[a-z0-9_]{1,121}"))throw new IllegalArgumentException("Invalid camera");
        return "/api/camera_proxy_stream/"+entity;
    }

    static byte[] next(InputStream stream) throws IOException {
        boolean boundary=false;
        int length=-1;
        StringBuilder line=new StringBuilder();
        for(int i=0;i<MAX_HEADERS;i++){
            int b=stream.read();
            if(b<0)throw new EOFException();
            if(b=='\r')continue;
            if(b!='\n'){line.append((char)b);continue;}
            String text=line.toString().trim();
            line.setLength(0);
            if(!boundary){
                if(text.isEmpty())continue;
                if(!text.startsWith("--"))throw new IOException("missing_boundary");
                if(text.endsWith("--"))throw new EOFException();
                boundary=true;
            }else if(text.isEmpty()){
                if(length<0)return jpeg(stream);
                byte[] frame=new byte[length];
                int offset=0;
                while(offset<length){
                    int n=stream.read(frame,offset,length-offset);
                    if(n<=0)throw new EOFException();
                    offset+=n;
                }
                return frame;
            }else if(text.toLowerCase(Locale.ROOT).startsWith("content-length:")){
                if(length>=0)throw new IOException("duplicate_length");
                try{length=Integer.parseInt(text.substring(15).trim());}
                catch(NumberFormatException e){throw new IOException("bad_length");}
                if(length<=0||length>MAX_FRAME)throw new IOException("frame_size");
            }
        }
        throw new IOException("headers_too_large");
    }

    /** Some native MJPEG cameras omit Content-Length. Accept only JPEG start and end markers in that case. */
    private static byte[] jpeg(InputStream stream) throws IOException {
        if(stream.read()!=0xff||stream.read()!=0xd8)throw new IOException("not_jpeg");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream(65536);
        bytes.write(0xff);bytes.write(0xd8);
        int previous=0;
        while(bytes.size()<MAX_FRAME){
            int b=stream.read();
            if(b<0)throw new EOFException();
            bytes.write(b);
            if(previous==0xff&&b==0xd9)return bytes.toByteArray();
            previous=b;
        }
        throw new IOException("frame_size");
    }
}
