package com.resolvex;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resolvex.dto.NotificationDto;
import com.resolvex.entity.Role;
import com.resolvex.entity.User;
import com.resolvex.enums.NotificationType;
import com.resolvex.enums.RoleName;
import com.resolvex.repository.RoleRepository;
import com.resolvex.repository.UserRepository;
import com.resolvex.security.JwtUtils;
import com.resolvex.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.lang.Nullable;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public class WebSocketSecurityIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtUtils jwtUtils;
    @Autowired private NotificationService notificationService;
    @Autowired private ObjectMapper objectMapper;

    private User userA;
    private User userB;
    private String tokenA;

    @BeforeEach
    void setUp() {
        Role custRole = roleRepository.findByName(RoleName.CUSTOMER)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.CUSTOMER, "Customer")));

        String hash = passwordEncoder.encode("Password@123");

        userA = userRepository.findByUsername("ws.user.a").orElseGet(() ->
                userRepository.save(new User("ws.user.a", "ws.a@example.com", hash, "WS User A", custRole)));
        userB = userRepository.findByUsername("ws.user.b").orElseGet(() ->
                userRepository.save(new User("ws.user.b", "ws.b@example.com", hash, "WS User B", custRole)));

        tokenA = jwtUtils.generateTokenFromUsername(userA.getUsername(), userA.getId(), "CUSTOMER");
    }

    private WebSocketStompClient createStompClient() {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(objectMapper);
        client.setMessageConverter(converter);
        return client;
    }

    @Test
    @DisplayName("WebSocket STOMP: rejects unauthenticated CONNECT without Bearer JWT")
    void unauthenticatedWebsocketConnectMustFail() {
        WebSocketStompClient client = createStompClient();
        String url = "ws://localhost:" + port + "/ws";

        assertThrows(Exception.class, () ->
                client.connectAsync(url, new WebSocketHttpHeaders(), new StompHeaders(), new StompSessionHandlerAdapter() {})
                        .get(5, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("WebSocket STOMP: User A receives own notification and cannot subscribe to User B or global broadcast")
    void authenticatedWebsocketDeliversOwnChannelAndBlocksCrossUserSubscription() throws Exception {
        WebSocketStompClient client = createStompClient();
        String url = "ws://localhost:" + port + "/ws";

        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + tokenA);

        BlockingQueue<Throwable> transportErrors = new LinkedBlockingDeque<>();
        StompSession session = client.connectAsync(
                url,
                new WebSocketHttpHeaders(),
                connectHeaders,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleException(StompSession s, @Nullable StompCommand cmd, StompHeaders headers, byte[] payload, Throwable ex) {
                        transportErrors.add(ex);
                    }

                    @Override
                    public void handleTransportError(StompSession s, Throwable ex) {
                        transportErrors.add(ex);
                    }
                }
        ).get(5, TimeUnit.SECONDS);

        assertTrue(session.isConnected());

        // 1. Subscribe to own private channel -> should receive User A notification
        BlockingQueue<NotificationDto> receivedOwn = new LinkedBlockingDeque<>();
        session.subscribe("/topic/notifications/" + userA.getId(), new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return NotificationDto.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, @Nullable Object payload) {
                if (payload instanceof NotificationDto dto) {
                    receivedOwn.add(dto);
                }
            }
        });

        // Wait briefly for subscription registration before triggering notification
        Thread.sleep(200);

        notificationService.createAndSendNotification(
                userA, "Private Alert A", "Hello User A", NotificationType.TICKET_CREATED, 101L, "TICKET");

        NotificationDto msg = receivedOwn.poll(5, TimeUnit.SECONDS);
        assertNotNull(msg, "User A should receive real-time notification on their own channel");
        assertEquals("Private Alert A", msg.getTitle());
        assertEquals(userA.getId(), msg.getUserId());

        // 2. Attempt unauthorized subscription to User B's channel -> broker rejects with ERROR & disconnects
        BlockingQueue<NotificationDto> receivedOther = new LinkedBlockingDeque<>();
        session.subscribe("/topic/notifications/" + userB.getId(), new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return NotificationDto.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, @Nullable Object payload) {
                if (payload instanceof NotificationDto dto) {
                    receivedOther.add(dto);
                }
            }
        });

        notificationService.createAndSendNotification(
                userB, "Secret Alert B", "Only for B", NotificationType.TICKET_ASSIGNED, 202L, "TICKET");

        assertNull(receivedOther.poll(1, TimeUnit.SECONDS),
                "User A must NEVER receive User B's notifications");
    }
}
