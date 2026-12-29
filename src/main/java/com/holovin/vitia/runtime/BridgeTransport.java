package com.holovin.vitia.runtime;

import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.Objects;

/** Blocking local IPC primitives. Use only on dedicated IO threads, never Paper's tick thread. */
public final class BridgeTransport {
    public static final int MAX_PAYLOAD=65536;
    private static final int MAGIC=0x56495449;
    private BridgeTransport() {}
    public static final class IncompatibleVersionException extends IOException {
        private final int observed;
        IncompatibleVersionException(int observed){super("unsupported version");this.observed=observed;}
        public int observed(){return observed;}
    }
    public enum Kind { SNAPSHOT, REQUEST, RECEIPT, ERROR, NAVIGATION_REQUEST, NAVIGATION_FEEDBACK, CRAFT_FEEDBACK }
    public record Frame(Kind kind, byte[] payload) {
        public Frame {
            Objects.requireNonNull(kind); Objects.requireNonNull(payload);
            if(payload.length>MAX_PAYLOAD) throw new IllegalArgumentException("payload too large");
            payload=payload.clone();
        }
        @Override public byte[] payload() { return payload.clone(); }
    }
    public static void write(OutputStream stream,Frame frame) throws IOException {
        var out=new DataOutputStream(stream);
        var bytes=frame.payload();
        out.writeInt(MAGIC);out.writeShort(BridgeContract.VERSION);
        out.writeByte(frame.kind().ordinal());out.writeInt(bytes.length);out.write(bytes);out.flush();
    }
    public static Frame read(InputStream stream) throws IOException {
        var in=new DataInputStream(stream);
        if(in.readInt()!=MAGIC) throw new IOException("invalid magic");
        int protocol=in.readUnsignedShort();
        if(protocol!=BridgeContract.VERSION) throw new IncompatibleVersionException(protocol);
        int kind=in.readUnsignedByte();
        if(kind>=Kind.values().length) throw new IOException("unknown frame kind");
        int length=in.readInt();
        if(length<0||length>MAX_PAYLOAD) throw new IOException("invalid payload length");
        byte[] bytes=new byte[length];in.readFully(bytes);
        return new Frame(Kind.values()[kind],bytes);
    }
    /** Caller owns channel and must enforce connection/read deadlines externally. */
    public static SocketChannel connect(Path socket) throws IOException {
        return SocketChannel.open(UnixDomainSocketAddress.of(socket));
    }
    /** Bind only in a private, service-owned directory; never unlink an existing socket here. */
    public static ServerSocketChannel listen(Path socket) throws IOException {
        var server=ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        try { server.bind(UnixDomainSocketAddress.of(socket));return server; }
        catch(IOException|RuntimeException e) {
            try { server.close(); } catch(IOException close) { e.addSuppressed(close); }
            throw e;
        }
    }
}
