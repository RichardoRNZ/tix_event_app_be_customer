package com.tixevents.app.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tixevents.app.config.RabbitConfig;
import com.tixevents.app.dto.BookingDTO;
import com.tixevents.app.dto.BookingRequest;
import com.tixevents.app.entity.Booking;
import com.tixevents.app.entity.BookingDetail;
import com.tixevents.app.entity.BookingOutbox;
import com.tixevents.app.entity.Event;
import com.tixevents.app.entity.SeatDetails;
import com.tixevents.app.entity.Transaction;
import com.tixevents.app.entity.User;
import com.tixevents.app.exception.SeatAlreadyBookedException;
import com.tixevents.app.mapper.BookingDetailMapperImpl;
import com.tixevents.app.mapper.BookingMapper;
import com.tixevents.app.mapper.BookingMapperImpl;
import com.tixevents.app.repository.BookingDetailRepository;
import com.tixevents.app.repository.BookingOutboxRepository;
import com.tixevents.app.repository.BookingRepository;
import com.tixevents.app.repository.EventRepository;
import com.tixevents.app.repository.SeatDetailsRepository;
import com.tixevents.app.repository.TransactionRepository;
import com.tixevents.app.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("BookingService - Unit Tests")
class BookingServiceTest {

    @Mock private BookingRepository bookingRepository;
    @Mock private BookingDetailRepository bookingDetailRepository;
    @Mock private BookingOutboxRepository bookingOutboxRepository;
    @Mock private TransactionRepository transactionRepository;
    @Mock private UserRepository userRepository;
    @Mock private SeatDetailsRepository seatDetailsRepository;
    @Mock private EventRepository eventRepository;
    @Mock private RabbitTemplate rabbitTemplate;

    private static final UUID EVENT_UUID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static final UUID SEAT_UUID_1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SEAT_UUID_2 = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private BookingMapper bookingMapper;
    private BookingService bookingService;

    @BeforeEach
    void setUp() {
        // pakai mapper asli (bukan mock) supaya mapping entity -> DTO ikut teruji
        BookingMapperImpl mapperImpl = new BookingMapperImpl();
        ReflectionTestUtils.setField(mapperImpl, "bookingDetailMapper", new BookingDetailMapperImpl());
        bookingMapper = mapperImpl;

        bookingService = new BookingService(
                bookingRepository,
                bookingDetailRepository,
                bookingOutboxRepository,
                transactionRepository,
                userRepository,
                seatDetailsRepository,
                eventRepository,
                bookingMapper,
                objectMapper,
                rabbitTemplate
        );
    }

    // SeatDetails immutable (tanpa setter): isi field lewat reflection (sama seperti Event)
    private SeatDetails seat(UUID uuid, Long id, BigDecimal price) {
        SeatDetails s = new SeatDetails();
        ReflectionTestUtils.setField(s, "id", id);
        ReflectionTestUtils.setField(s, "uuid", uuid);
        ReflectionTestUtils.setField(s, "price", price);
        return s;
    }

    // Event immutable (tanpa setter): isi field lewat reflection supaya nggak perlu stubbing mock
    private Event event(UUID uuid, Long id, String name) {
        Event e = new Event();
        ReflectionTestUtils.setField(e, "id", id);
        ReflectionTestUtils.setField(e, "uuid", uuid);
        ReflectionTestUtils.setField(e, "name", name);
        return e;
    }

    private void givenEvent(String name) {
        when(eventRepository.findByUuid(EVENT_UUID)).thenReturn(Optional.of(event(EVENT_UUID, 7L, name)));
    }

    private User sampleUser() {
        User user = new User();
        user.setId(1L);
        user.setName("John Doe");
        user.setEmail("john@example.com");
        return user;
    }

    private Booking sampleBooking(String status, LocalDateTime expiresAt) {
        Booking booking = new Booking();
        booking.setId(10L);
        booking.setUser(sampleUser());
        booking.setNoBooking("BKG-123456");
        booking.setStatus(status);
        booking.setExpiresAt(expiresAt);
        booking.setEvent(event(EVENT_UUID, 7L, "Symphony of The Night"));

        BookingDetail detail1 = new BookingDetail();
        detail1.setId(101L);
        detail1.setSeatDetailsId(501L);
        detail1.setSeatNumber("Kursi #501");
        detail1.setPrice(BigDecimal.valueOf(500000));
        detail1.setIsActive(true);

        booking.setBookingDetails(new ArrayList<>(List.of(detail1)));
        return booking;
    }

    // -------------------------------------------------------------------------
    // createBooking
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("createBooking")
    class CreateBookingTests {

        @Test
        @DisplayName("Returns existing booking if idempotency key matches")
        void testIdempotentBooking() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-1");

            Booking existing = sampleBooking("PENDING", LocalDateTime.now().plusMinutes(10));
            when(bookingRepository.findByIdempotencyKey("idem-key-1")).thenReturn(Optional.of(existing));

            BookingDTO result = bookingService.createBooking(req, "john@example.com");

            assertEquals(existing.getNoBooking(), result.getNoBooking());
            verify(bookingRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("Throws IllegalArgumentException if user not found")
        void testUserNotFound() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-2");
            when(bookingRepository.findByIdempotencyKey("idem-key-2")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("unknown@example.com")).thenReturn(Optional.empty());

            assertThrows(IllegalArgumentException.class, () ->
                bookingService.createBooking(req, "unknown@example.com")
            );
        }

        @Test
        @DisplayName("Throws SeatAlreadyBookedException if seats are already active")
        void testSeatsAlreadyBooked() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-3");
            req.setEventUuid(EVENT_UUID.toString());
            req.setSeatDetailsIds(List.of(SEAT_UUID_1.toString(), SEAT_UUID_2.toString()));

            when(bookingRepository.findByIdempotencyKey("idem-key-3")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));
            givenEvent("Jazz Festival");
            SeatDetails seat1 = seat(SEAT_UUID_1, 501L, BigDecimal.valueOf(500000));
            SeatDetails seat2 = seat(SEAT_UUID_2, 502L, BigDecimal.valueOf(500000));
            when(seatDetailsRepository.findAllByUuidIn(any())).thenReturn(List.of(seat1, seat2));
            when(bookingDetailRepository.findActiveSeatDetailsIds(List.of(501L, 502L))).thenReturn(List.of(501L));

            assertThrows(SeatAlreadyBookedException.class, () ->
                bookingService.createBooking(req, "john@example.com")
            );
        }

        @Test
        @DisplayName("Successfully creates booking, details, and outbox")
        void testCreateBookingSuccess() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-4");
            req.setSeatDetailsIds(List.of(SEAT_UUID_1.toString()));
            req.setSeatNumbers(List.of("VIP-1"));
            req.setEventUuid(EVENT_UUID.toString());

            when(bookingRepository.findByIdempotencyKey("idem-key-4")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));
            givenEvent("Jazz Festival");
            // harga 750000 datang dari seat_details, bukan dari request
            SeatDetails seat1 = seat(SEAT_UUID_1, 501L, BigDecimal.valueOf(750000));
            when(seatDetailsRepository.findAllByUuidIn(any())).thenReturn(List.of(seat1));
            when(bookingDetailRepository.findActiveSeatDetailsIds(List.of(501L))).thenReturn(Collections.emptyList());
            when(bookingRepository.saveAndFlush(any(Booking.class))).thenAnswer(i -> {
                Booking b = i.getArgument(0);
                b.setId(100L);
                return b;
            });

            BookingDTO created = bookingService.createBooking(req, "john@example.com");

            assertNotNull(created);
            assertEquals("PENDING", created.getStatus());
            assertEquals("Jazz Festival", created.getEventName());
            assertEquals(EVENT_UUID.toString(), created.getEventUuid());
            assertEquals(1, created.getBookingDetails().size());
            assertEquals(BigDecimal.valueOf(750000), created.getBookingDetails().get(0).getPrice());
            assertEquals("VIP-1", created.getBookingDetails().get(0).getSeatNumber());

            assertEquals(501L, created.getBookingDetails().get(0).getSeatDetailsId());

            verify(bookingOutboxRepository).save(any(BookingOutbox.class));
        }

        @Test
        @DisplayName("Throws 422 if seat has no price in seat_details")
        void testSeatWithoutPrice() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-9");
            req.setEventUuid(EVENT_UUID.toString());
            req.setSeatDetailsIds(List.of(SEAT_UUID_1.toString()));

            when(bookingRepository.findByIdempotencyKey("idem-key-9")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));
            givenEvent("Jazz Festival");
            SeatDetails seat1 = seat(SEAT_UUID_1, 501L, null);
            when(seatDetailsRepository.findAllByUuidIn(any())).thenReturn(List.of(seat1));
            when(bookingDetailRepository.findActiveSeatDetailsIds(List.of(501L))).thenReturn(Collections.emptyList());

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                bookingService.createBooking(req, "john@example.com")
            );
            assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex.getStatusCode());
            verify(bookingRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("Throws 400 if event UUID is malformed")
        void testInvalidEventUuid() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-7");
            req.setEventUuid("bukan-uuid");
            req.setSeatDetailsIds(List.of(SEAT_UUID_1.toString()));

            when(bookingRepository.findByIdempotencyKey("idem-key-7")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                bookingService.createBooking(req, "john@example.com")
            );
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            verifyNoInteractions(eventRepository);
        }

        @Test
        @DisplayName("Throws 404 if event UUID not found in events")
        void testEventUuidNotFound() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-8");
            req.setEventUuid(EVENT_UUID.toString());
            req.setSeatDetailsIds(List.of(SEAT_UUID_1.toString()));

            when(bookingRepository.findByIdempotencyKey("idem-key-8")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));
            when(eventRepository.findByUuid(EVENT_UUID)).thenReturn(Optional.empty());

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                bookingService.createBooking(req, "john@example.com")
            );
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        }

        @Test
        @DisplayName("Throws 400 if seat UUID is malformed")
        void testInvalidSeatUuid() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-5");
            req.setEventUuid(EVENT_UUID.toString());
            req.setSeatDetailsIds(List.of("bukan-uuid"));

            when(bookingRepository.findByIdempotencyKey("idem-key-5")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));
            givenEvent("Jazz Festival");

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                bookingService.createBooking(req, "john@example.com")
            );
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        @Test
        @DisplayName("Throws 404 if seat UUID not found in seat_details")
        void testSeatUuidNotFound() {
            BookingRequest.CreateBookingRequest req = new BookingRequest.CreateBookingRequest();
            req.setIdempotencyKey("idem-key-6");
            req.setEventUuid(EVENT_UUID.toString());
            req.setSeatDetailsIds(List.of(SEAT_UUID_1.toString()));

            when(bookingRepository.findByIdempotencyKey("idem-key-6")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(sampleUser()));
            givenEvent("Jazz Festival");
            when(seatDetailsRepository.findAllByUuidIn(any())).thenReturn(Collections.emptyList());

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                bookingService.createBooking(req, "john@example.com")
            );
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        }
    }

    // -------------------------------------------------------------------------
    // handlePayment
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("handlePayment")
    class HandlePaymentTests {

        @Test
        @DisplayName("Throws ResponseStatusException (404) if booking not found")
        void testBookingNotFound() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-NONEXIST");
            when(bookingRepository.findByNoBookingWithLock("BKG-NONEXIST")).thenReturn(Optional.empty());

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> bookingService.handlePayment(req, null));
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        }

        @Test
        @DisplayName("Returns existing booking if already CONFIRMED and isPaid is true (Idempotent)")
        void testAlreadyConfirmedIdempotent() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(true);

            Booking confirmed = sampleBooking("CONFIRMED", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(confirmed));

            Booking result = bookingService.handlePayment(req, null);
            assertEquals("CONFIRMED", result.getStatus());
            verify(transactionRepository, never()).save(any());
        }

        @Test
        @DisplayName("Throws IllegalStateException if trying to cancel already CONFIRMED booking")
        void testCancelConfirmedBookingThrows() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(false);

            Booking confirmed = sampleBooking("CONFIRMED", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(confirmed));

            assertThrows(IllegalStateException.class, () -> bookingService.handlePayment(req, null));
        }

        @Test
        @DisplayName("Throws IllegalStateException if status is already FAILED or EXPIRED")
        void testAlreadyFailedOrExpiredThrows() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(true);

            Booking failed = sampleBooking("FAILED", LocalDateTime.now().minusMinutes(1));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(failed));

            assertThrows(IllegalStateException.class, () -> bookingService.handlePayment(req, null));
        }

        @Test
        @DisplayName("Expires booking if expiresAt has passed; publishes payment.failed to RabbitMQ")
        void testPaymentExpiredTriggersExpireBooking() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(true);

            Booking expired = sampleBooking("PENDING", LocalDateTime.now().minusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(expired));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

            Booking result = bookingService.handlePayment(req, null);

            assertEquals("EXPIRED", result.getStatus());
            verify(bookingDetailRepository).deactivateByBookingId(expired.getId());
            verify(rabbitTemplate).convertAndSend(eq(RabbitConfig.EXCHANGE), eq("payment.failed"), any(Map.class));
        }

        @Test
        @DisplayName("Payment failed / cancelled: sets FAILED, deactivates seats, publishes payment.failed")
        void testPaymentCancelled() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(false);
            req.setTotalPrice(BigDecimal.valueOf(500000));

            Booking pending = sampleBooking("PENDING", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

            Booking result = bookingService.handlePayment(req, null);

            assertEquals("FAILED", result.getStatus());
            verify(bookingDetailRepository).deactivateByBookingId(pending.getId());
            verify(rabbitTemplate).convertAndSend(eq(RabbitConfig.EXCHANGE), eq("payment.failed"), any(Map.class));
            verify(transactionRepository, never()).save(any());
        }

        @Test
        @DisplayName("Payment success: sets CONFIRMED, saves transaction, publishes payment.completed")
        void testPaymentSuccess() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(true);
            req.setPaymentMethod("BCA_VA");
            req.setIdempotencyKey("idem-tx-1");
            req.setTotalPrice(BigDecimal.valueOf(500000));

            Booking pending = sampleBooking("PENDING", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));
            when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> {
                Transaction tx = i.getArgument(0);
                tx.setId(99L);
                return tx;
            });

            Booking result = bookingService.handlePayment(req, null);

            assertEquals("CONFIRMED", result.getStatus());
            verify(transactionRepository).save(any(Transaction.class));
            verify(rabbitTemplate).convertAndSend(eq(RabbitConfig.EXCHANGE), eq("payment.completed"), any(Map.class));
            // outbox record is NOT saved in handlePayment after switching to direct RabbitMQ publish
            verify(bookingOutboxRepository, never()).save(any(BookingOutbox.class));
        }
    }

    // -------------------------------------------------------------------------
    // expireBooking and processExpiredBookings
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("expireBooking and processExpiredBookings")
    class ExpirationTests {

        @Test
        @DisplayName("expireBooking skips if booking is not PENDING")
        void testExpireBookingSkipsNonPending() {
            Booking confirmed = sampleBooking("CONFIRMED", LocalDateTime.now().minusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(confirmed));

            Booking result = bookingService.expireBooking(confirmed);

            assertEquals("CONFIRMED", result.getStatus());
            verify(bookingDetailRepository, never()).deactivateByBookingId(any());
            verifyNoInteractions(rabbitTemplate);
        }

        @Test
        @DisplayName("processExpiredBookings processes batch of expired bookings")
        void testProcessExpiredBookings() {
            Booking b1 = sampleBooking("PENDING", LocalDateTime.now().minusMinutes(5));
            Booking b2 = sampleBooking("PENDING", LocalDateTime.now().minusMinutes(10));
            b2.setNoBooking("BKG-789012");

            when(bookingRepository.findExpiredBookings(eq("PENDING"), any(LocalDateTime.class), any(Pageable.class)))
                    .thenReturn(List.of(b1, b2));
            when(bookingRepository.findByNoBookingWithLock(b1.getNoBooking())).thenReturn(Optional.of(b1));
            when(bookingRepository.findByNoBookingWithLock(b2.getNoBooking())).thenReturn(Optional.of(b2));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

            int count = bookingService.processExpiredBookings();

            assertEquals(2, count);
            assertEquals("EXPIRED", b1.getStatus());
            assertEquals("EXPIRED", b2.getStatus());
        }
    }

    // -------------------------------------------------------------------------
    // RabbitMQ publishing — routing keys and payload content
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("RabbitMQ publishing")
    class RabbitMQPublishingTests {

        @Test
        @DisplayName("Payment success: publishes to payment.completed with status CONFIRMED and transactionId in payload")
        @SuppressWarnings("unchecked")
        void testPaymentSuccessPayload() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(true);
            req.setPaymentMethod("BCA_VA");
            req.setIdempotencyKey("idem-tx-1");
            req.setTotalPrice(BigDecimal.valueOf(500000));

            Booking pending = sampleBooking("PENDING", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));
            when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> {
                Transaction tx = i.getArgument(0);
                tx.setId(99L);
                return tx;
            });

            bookingService.handlePayment(req, null);

            ArgumentCaptor<Map> payloadCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(
                    eq(RabbitConfig.EXCHANGE), eq("payment.completed"), payloadCaptor.capture());

            Map<String, Object> payload = (Map<String, Object>) payloadCaptor.getValue();
            assertEquals("CONFIRMED", payload.get("status"));
            assertEquals("john@example.com", payload.get("customerEmail"));
            assertEquals("BKG-123456", payload.get("noBooking"));
            assertEquals(99L, payload.get("transactionId"));
        }

        @Test
        @DisplayName("Payment failed: publishes to payment.failed with status FAILED and no transactionId")
        @SuppressWarnings("unchecked")
        void testPaymentFailedPayload() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(false);
            req.setTotalPrice(BigDecimal.valueOf(500000));

            Booking pending = sampleBooking("PENDING", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

            bookingService.handlePayment(req, null);

            ArgumentCaptor<Map> payloadCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(
                    eq(RabbitConfig.EXCHANGE), eq("payment.failed"), payloadCaptor.capture());

            Map<String, Object> payload = (Map<String, Object>) payloadCaptor.getValue();
            assertEquals("FAILED", payload.get("status"));
            assertEquals("john@example.com", payload.get("customerEmail"));
            assertEquals("BKG-123456", payload.get("noBooking"));
            assertNotNull(payload.get("totalPrice"));
            assertEquals(false, payload.containsKey("transactionId"));
        }

        @Test
        @DisplayName("Expired booking: publishes to payment.failed with status EXPIRED")
        @SuppressWarnings("unchecked")
        void testExpireBookingPayload() {
            Booking pending = sampleBooking("PENDING", LocalDateTime.now().minusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

            bookingService.expireBooking(pending);

            ArgumentCaptor<Map> payloadCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(
                    eq(RabbitConfig.EXCHANGE), eq("payment.failed"), payloadCaptor.capture());

            Map<String, Object> payload = (Map<String, Object>) payloadCaptor.getValue();
            assertEquals("EXPIRED", payload.get("status"));
            assertEquals("john@example.com", payload.get("customerEmail"));
            assertEquals("BKG-123456", payload.get("noBooking"));
        }

        @Test
        @DisplayName("Expired booking with null email: does NOT publish to RabbitMQ")
        void testExpireBookingNullEmailSkipsPublish() {
            Booking pending = sampleBooking("PENDING", LocalDateTime.now().minusMinutes(5));
            pending.setUser(null);
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

            bookingService.expireBooking(pending);

            verifyNoInteractions(rabbitTemplate);
        }

        @Test
        @DisplayName("Payment success payload contains correct eventName and seats")
        @SuppressWarnings("unchecked")
        void testPaymentSuccessPayloadEventNameAndSeats() {
            BookingRequest.PaymentRequest req = new BookingRequest.PaymentRequest();
            req.setNoBooking("BKG-123456");
            req.setIsPaid(true);
            req.setTotalPrice(BigDecimal.valueOf(500000));

            Booking pending = sampleBooking("PENDING", LocalDateTime.now().plusMinutes(5));
            when(bookingRepository.findByNoBookingWithLock("BKG-123456")).thenReturn(Optional.of(pending));
            when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));
            when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));

            bookingService.handlePayment(req, null);

            ArgumentCaptor<Map> payloadCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(
                    eq(RabbitConfig.EXCHANGE), eq("payment.completed"), payloadCaptor.capture());

            Map<String, Object> payload = (Map<String, Object>) payloadCaptor.getValue();
            assertEquals("Symphony of The Night", payload.get("eventName"));
            assertNotNull(payload.get("seats"));
            assertEquals("John Doe", payload.get("customerName"));
        }
    }
}
