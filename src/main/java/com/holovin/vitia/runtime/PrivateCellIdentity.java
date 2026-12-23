package com.holovin.vitia.runtime;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Keep the key inside the trusted Paper adapter; never publish it with snapshots. */
public final class PrivateCellIdentity {
    private final SecretKeySpec key;
    public PrivateCellIdentity(byte[] secret){
        if(secret.length!=32)throw new IllegalArgumentException("32-byte key required");
        key=new SecretKeySpec(secret.clone(),"HmacSHA256");
    }
    private String digest(String domain,UUID world,int... coordinates){
        Objects.requireNonNull(world);
        try{
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(domain.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte)0);
            var data=ByteBuffer.allocate(16+4*coordinates.length);
            data.putLong(world.getMostSignificantBits()).putLong(world.getLeastSignificantBits());
            for(int coordinate:coordinates)data.putInt(coordinate);
            return HexFormat.of().formatHex(mac.doFinal(data.array()));
        }catch(GeneralSecurityException e){throw new IllegalStateException("HMAC unavailable",e);}
    }
    public String world(UUID world){return digest("vitia-world-v1",world);}
    public String cell(UUID world,int x,int y,int z){return digest("vitia-cell-v1",world,x,y,z);}
    public RoutePlanner.Edge edge(UUID world,int x,int y,int z,int nextX,int nextY,int nextZ){
        return new RoutePlanner.Edge(cell(world,x,y,z),cell(world,nextX,nextY,nextZ));
    }
}
