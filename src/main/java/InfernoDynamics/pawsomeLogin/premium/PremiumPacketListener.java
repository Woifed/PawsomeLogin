package InfernoDynamics.pawsomeLogin.premium;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerEncryptionRequest;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerLoginSuccess;
import io.netty.channel.Channel;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Packet-based premium (online-mode) verification.
 *
 * Flow: LOGIN_START -> ENCRYPTION_REQUEST (encrypted reply expected) ->
 * vanilla LOGIN_SUCCESS is swallowed while pending -> ENCRYPTION_RESPONSE ->
 * netty ciphers enabled -> async Mojang hasJoined -> LOGIN_SUCCESS re-emitted
 * (or let vanilla's own one through when verification must fall back).
 */
public class PremiumPacketListener extends PacketListenerAbstract {

    public enum State {
        PENDING,
        VERIFYING,
        DONE,
        PASSTHROUGH
    }

    public record VerifiedLogin(String username, UUID mojangUuid, long timestamp) {}

    private static final long VERIFIED_TTL_MS = 60_000L;
    private static final long TIMEOUT_SECONDS = 10L;

    private final PremiumEncryptionManager encryptionManager;
    private final Logger logger;
    private final boolean verifyIp;
    private final Map<User, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, VerifiedLogin> verifiedByAddress = new ConcurrentHashMap<>();
    private final ExecutorService verifierExecutor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "PawsomeLogin-PremiumVerifier");
        thread.setDaemon(true);
        return thread;
    });

    private Predicate<String> premiumCheck;
    private BiPredicate<String, UUID> premiumVerifier;
    private BiPredicate<String, UUID> linkCompleter;

    private static final class Session {
        final User user;
        final Channel channel;
        final String username;
        final String addressKey;
        final byte[] verifyToken;
        volatile State state = State.PENDING;
        volatile UserProfile captured;
        volatile boolean capturedStrict;

        Session(User user, Channel channel, String username, String addressKey, byte[] verifyToken) {
            this.user = user;
            this.channel = channel;
            this.username = username;
            this.addressKey = addressKey;
            this.verifyToken = verifyToken;
        }
    }

    public PremiumPacketListener(PremiumEncryptionManager encryptionManager, Logger logger, boolean verifyIp) {
        super(PacketListenerPriority.NORMAL);
        this.encryptionManager = encryptionManager;
        this.logger = logger;
        this.verifyIp = verifyIp;
    }

    public void setPremiumCheck(Predicate<String> premiumCheck) {
        this.premiumCheck = premiumCheck;
    }

    public void setPremiumVerifier(BiPredicate<String, UUID> premiumVerifier) {
        this.premiumVerifier = premiumVerifier;
    }

    public void setLinkCompleter(BiPredicate<String, UUID> linkCompleter) {
        this.linkCompleter = linkCompleter;
    }

    public static String addressKey(SocketAddress address) {
        if (!(address instanceof InetSocketAddress inet)) {
            return "";
        }
        String host = inet.getAddress() != null ? inet.getAddress().getHostAddress() : inet.getHostString();
        return host + ":" + inet.getPort();
    }

    public VerifiedLogin takeVerified(String addressKey, String username) {
        VerifiedLogin verified = verifiedByAddress.get(addressKey);
        if (verified == null) {
            return null;
        }
        if (username == null || !verified.username().equalsIgnoreCase(username)) {
            logger.warning("Премиум-вход отклонён: handshake был для "
                    + verified.username() + ", но игрок подключился как " + username);
            return null;
        }
        if (System.currentTimeMillis() - verified.timestamp() > VERIFIED_TTL_MS) {
            verifiedByAddress.remove(addressKey);
            return null;
        }
        verifiedByAddress.remove(addressKey);
        return verified;
    }

    public void removeVerified(String addressKey) {
        verifiedByAddress.remove(addressKey);
    }

    public void close() {
        sessions.clear();
        verifiedByAddress.clear();
        verifierExecutor.shutdownNow();
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        User user = event.getUser();
        sessions.remove(user);
        removeVerified(addressKey(user.getAddress()));
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Login.Client.LOGIN_START) {
            String username = new WrapperLoginClientLoginStart(event).getUsername();
            startHandshake(event.getUser(), username);
        } else if (event.getPacketType() == PacketType.Login.Client.ENCRYPTION_RESPONSE) {
            // vanilla never sent a request in offline mode, so it must not see this packet
            event.setCancelled(true);
            Session session = sessions.get(event.getUser());
            if (session != null && session.state == State.PENDING) {
                handleEncryptionResponse(session, event);
            }
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Login.Server.LOGIN_SUCCESS) {
            return;
        }

        User user = event.getUser();
        Session session = sessions.get(user);
        if (session == null) {
            return;
        }

        switch (session.state) {
            case PENDING, VERIFYING -> {
                WrapperLoginServerLoginSuccess success = new WrapperLoginServerLoginSuccess(event);
                session.captured = copyProfile(success.getUserProfile());
                session.capturedStrict = success.isStrictErrorHandling();
                event.setCancelled(true);
                // InternalPacketListener already flipped the encoder state for the
                // packet we just swallowed - put it back so the re-sent
                // LOGIN_SUCCESS below is still encoded as a login packet.
                user.setEncoderState(ConnectionState.LOGIN);
            }
            case PASSTHROUGH -> session.state = State.DONE;
            case DONE -> {
                // our own LOGIN_SUCCESS, let it through
            }
        }
    }

    private void startHandshake(User user, String username) {
        if (username == null || username.isEmpty()) {
            return;
        }
        if (premiumCheck == null || !premiumCheck.test(username)) {
            return;
        }
        if (sessions.containsKey(user)) {
            return;
        }
        Channel channel = user.getChannel() instanceof Channel ch ? ch : null;
        if (channel == null) {
            return;
        }

        byte[] verifyToken = encryptionManager.generateVerifyToken();
        Session session = new Session(user, channel, username, addressKey(user.getAddress()), verifyToken);
        sessions.put(user, session);

        logger.info("Проверка лицензии " + username);
        user.sendPacketSilently(new WrapperLoginServerEncryptionRequest(
                "", encryptionManager.getEncodedPublicKey(), verifyToken));

        try {
            channel.eventLoop().schedule(() -> {
                if (session.state == State.PENDING || session.state == State.VERIFYING) {
                    logger.warning("Игрок " + session.username + " не прошёл проверку лицензии");
                    resolve(session, false, null);
                }
            }, TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (RejectedExecutionException ignored) {
            // channel already closed
        }
    }

    private void handleEncryptionResponse(Session session, PacketReceiveEvent event) {
        try {
            WrapperLoginClientEncryptionResponse response = new WrapperLoginClientEncryptionResponse(event);
            byte[] encryptedToken = response.getEncryptedVerifyToken().orElse(null);
            if (encryptedToken == null) {
                logger.warning("Отсутствует проверочный токен от " + session.username);
                resolve(session, false, null);
                return;
            }

            byte[] sharedSecret = response.getSecretKey(encryptionManager.getPrivateKey()).getEncoded();
            byte[] verifyToken = encryptionManager.decryptRSA(encryptedToken);

            // The client already switched its pipeline to encryption, mirror it before
            // anything else so a fallback LOGIN_SUCCESS is still readable for it.
            javax.crypto.Cipher encryptCipher = encryptionManager.createAESCipher(sharedSecret, true);
            javax.crypto.Cipher decryptCipher = encryptionManager.createAESCipher(sharedSecret, false);
            session.channel.pipeline().addBefore("prepender", "premium-encrypt", new CipherEncoder(encryptCipher));
            session.channel.pipeline().addBefore("splitter", "premium-decrypt", new CipherDecoder(decryptCipher));

            if (!java.security.MessageDigest.isEqual(session.verifyToken, verifyToken)) {
                logger.warning("Несовпадение проверочного токена для " + session.username);
                resolve(session, false, null);
                return;
            }

            session.state = State.VERIFYING;
            verifyAsync(session, sharedSecret);
        } catch (Exception e) {
            logger.warning("Не удалось обработать ответ на шифрование для " + session.username + ": " + e.getMessage());
            resolve(session, false, null);
        }
    }

    private void verifyAsync(Session session, byte[] sharedSecret) {
        final String serverHash;
        try {
            serverHash = encryptionManager.computeServerHash(sharedSecret);
        } catch (Exception e) {
            logger.warning("Не удалось вычислить хеш сервера для " + session.username + ": " + e.getMessage());
            resolve(session, false, null);
            return;
        }

        String ip = null;
        if (verifyIp && session.user.getAddress() != null
                && session.user.getAddress().getAddress() != null) {
            ip = session.user.getAddress().getAddress().getHostAddress();
        }
        final String requestIp = ip;

        verifierExecutor.execute(() -> {
            PremiumEncryptionManager.VerifiedPremium result =
                    encryptionManager.hasJoined(session.username, serverHash, requestIp);

            try {
                session.channel.eventLoop().execute(() -> {
                    if (session.state != State.VERIFYING) {
                        return;
                    }
                    if (result == null) {
                        logger.info("Проверка лицензии не пройдена для " + session.username);
                        resolve(session, false, null);
                        return;
                    }
                    if (premiumVerifier == null || !premiumVerifier.test(session.username, result.mojangUUID())) {
                        if (linkCompleter == null || !linkCompleter.test(session.username, result.mojangUUID())) {
                            logger.info("Премиум-аккаунт " + session.username
                                    + " не привязан к этому игроку, используется вход по паролю");
                            resolve(session, false, null);
                            return;
                        }
                        logger.info("Премиум-аккаунт " + session.username
                                + " привязан после проверки лицензии (" + result.mojangUUID() + ")");
                    }
                    logger.info("Премиум-аккаунт подтверждён: " + session.username + " (" + result.mojangUUID() + ")");
                    resolve(session, true, result.mojangUUID());
                });
            } catch (RejectedExecutionException ignored) {
                // channel already closed
            }
        });
    }

    private void resolve(Session session, boolean verified, UUID mojangUuid) {
        if (session.state != State.PENDING && session.state != State.VERIFYING) {
            return;
        }

        if (verified && mojangUuid != null) {
            verifiedByAddress.put(session.addressKey,
                    new VerifiedLogin(session.username, mojangUuid, System.currentTimeMillis()));
        }

        if (session.captured != null) {
            session.state = State.DONE;
            session.user.sendPacket(new WrapperLoginServerLoginSuccess(session.captured, session.capturedStrict));
        } else {
            session.state = State.PASSTHROUGH;
        }
    }

    private static UserProfile copyProfile(UserProfile profile) {
        if (profile == null) {
            return null;
        }
        List<com.github.retrooper.packetevents.protocol.player.TextureProperty> textures =
                profile.getTextureProperties();
        List<com.github.retrooper.packetevents.protocol.player.TextureProperty> copy =
                textures != null ? new ArrayList<>(textures) : new ArrayList<>();
        return new UserProfile(profile.getUUID(), profile.getName(), copy);
    }
}
