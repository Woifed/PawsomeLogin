package InfernoDynamics.pawsomeLogin.premium;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageDecoder;

import javax.crypto.Cipher;
import java.util.List;

public class CipherDecoder extends MessageToMessageDecoder<ByteBuf> {

    private final Cipher cipher;

    public CipherDecoder(Cipher cipher) {
        this.cipher = cipher;
    }

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf msg, List<Object> out) throws Exception {
        int readable = msg.readableBytes();
        if (readable <= 0) {
            return;
        }
        byte[] input = new byte[readable];
        msg.readBytes(input);
        byte[] decrypted = cipher.update(input);
        if (decrypted == null || decrypted.length == 0) {
            return;
        }
        out.add(ctx.alloc().buffer(decrypted.length).writeBytes(decrypted));
    }
}
