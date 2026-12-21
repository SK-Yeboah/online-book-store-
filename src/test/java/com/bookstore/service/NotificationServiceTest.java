package com.bookstore.service;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.dto.response.NotificationResponse;
import com.bookstore.dto.response.PagedResponse;
import com.bookstore.entity.Notification;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import com.bookstore.enums.ReferenceType;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.notification.NotificationIdempotencyKeyGenerator;
import com.bookstore.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationService")
class NotificationServiceTest {

    private static final long RECIPIENT_ID = 7L;
    private static final long NOTIFICATION_ID = 11L;
    private static final Instant CREATED_AT = Instant.parse("2026-12-15T12:00:00Z");

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    private NotificationService notificationService;

    private User recipient;

    @BeforeEach
    void setUp() {
        recipient = new User("sam", "password", "sam@example.com", User.Role.ROLE_USER);
        ReflectionTestUtils.setField(recipient, "id", RECIPIENT_ID);
        notificationService = new NotificationService(
                notificationRepository, new NotificationIdempotencyKeyGenerator(), transactionTemplate);
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            if (callback == null) {
                return null;
            }
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
    }

    @Nested
    @DisplayName("createNotification")
    class CreateNotification {

        @Test
        @DisplayName("persists a valid linked notification and returns the saved response")
        void createsValidNotification() {
            NotificationRequest request = request("Order placed", "Your order is in.", NotificationType.ORDER_PLACED, "order-1");
            Notification stored = stampPersisted(new Notification(
                    "Order placed",
                    "Your order is in.",
                    NotificationType.ORDER_PLACED,
                    "order-1",
                    recipient,
                    "ORDER_PLACED:order-1"));
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("ORDER_PLACED"), eq("order-1"), eq(RECIPIENT_ID), eq("ORDER_PLACED:order-1")))
                    .thenReturn(1);
            when(notificationRepository.findByRecipientIdAndIdempotencyKey(RECIPIENT_ID, "ORDER_PLACED:order-1"))
                    .thenReturn(Optional.of(stored));

            NotificationResponse response = notificationService.createNotification(request, recipient);

            assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
            assertThat(response.title()).isEqualTo("Order placed");
            assertThat(response.message()).isEqualTo("Your order is in.");
            assertThat(response.type()).isEqualTo(NotificationType.ORDER_PLACED);
            assertThat(response.referenceType()).isEqualTo(ReferenceType.ORDER);
            assertThat(response.referenceId()).isEqualTo("order-1");
            assertThat(response.read()).isFalse();
            assertThat(response.createdAt()).isEqualTo(CREATED_AT);
            assertThat(response.readAt()).isNull();

            verify(notificationRepository).insertOrReuse(
                    eq("Order placed"),
                    eq("Your order is in."),
                    eq("ORDER_PLACED"),
                    eq("order-1"),
                    eq(RECIPIENT_ID),
                    eq("ORDER_PLACED:order-1"));
            verify(notificationRepository).findByRecipientIdAndIdempotencyKey(
                    RECIPIENT_ID, "ORDER_PLACED:order-1");
        }

        @ParameterizedTest
        @EnumSource(value = NotificationType.class, names = {"WELCOME", "SECURITY_ALERT"})
        @DisplayName("creates a notification that does not use a reference id")
        void createsNotificationWithoutReferenceId(NotificationType type) {
            String eventId = type == NotificationType.SECURITY_ALERT ? "EVENT-1" : null;
            Notification stored = stampPersisted(new Notification(
                    "Hello", "Account notice", type, null, recipient,
                    type == NotificationType.WELCOME ? "WELCOME" : "SECURITY_ALERT:EVENT-1"));
            when(notificationRepository.insertOrReuse(any(), any(), eq(type.name()), eq(null), eq(RECIPIENT_ID), any()))
                    .thenReturn(1);
            when(notificationRepository.findByRecipientIdAndIdempotencyKey(eq(RECIPIENT_ID), any()))
                    .thenReturn(Optional.of(stored));

            NotificationResponse response = notificationService.createNotification(
                    new NotificationRequest("Hello", "Account notice", type, null, eventId), recipient);

            assertThat(response.type()).isEqualTo(type);
            assertThat(response.referenceId()).isNull();
            assertThat(response.referenceType()).isNull();
            verify(notificationRepository).insertOrReuse(
                    eq("Hello"), eq("Account notice"), eq(type.name()), eq(null), eq(RECIPIENT_ID), any());
        }

        @Test
        @DisplayName("rejects a null recipient")
        void rejectsNullRecipient() {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", "Welcome", NotificationType.WELCOME, null), null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Recipient is required");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("rejects a recipient that has not been saved")
        void rejectsRecipientWithoutId() {
            User unsaved = new User("sam", "password", "sam@example.com", User.Role.ROLE_USER);

            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", "Welcome", NotificationType.WELCOME, null), unsaved))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Recipient is required");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("rejects a null request")
        void rejectsNullRequest() {
            assertThatThrownBy(() -> notificationService.createNotification(null, recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Notification request is required");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("rejects a missing title")
        void rejectsMissingTitle(String title) {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request(title, "Welcome", NotificationType.WELCOME, null), recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Title is required");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" "})
        @DisplayName("rejects a missing message")
        void rejectsMissingMessage(String message) {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", message, NotificationType.WELCOME, null), recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Message is required");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("accepts a message of exactly 1000 characters")
        void acceptsMessageAtEntityLimit() {
            String message = "m".repeat(1000);
            Notification stored = stampPersisted(new Notification(
                    "Hello", message, NotificationType.WELCOME, null, recipient, "WELCOME"));
            when(notificationRepository.insertOrReuse(
                    eq("Hello"), eq(message), eq("WELCOME"), eq(null), eq(RECIPIENT_ID), eq("WELCOME")))
                    .thenReturn(1);
            when(notificationRepository.findByRecipientIdAndIdempotencyKey(RECIPIENT_ID, "WELCOME"))
                    .thenReturn(Optional.of(stored));

            NotificationResponse response = notificationService.createNotification(
                    request("Hello", message, NotificationType.WELCOME, null), recipient);

            assertThat(response.message()).hasSize(1000);
            verify(notificationRepository).insertOrReuse(
                    eq("Hello"), eq(message), eq("WELCOME"), eq(null), eq(RECIPIENT_ID), eq("WELCOME"));
        }

        @Test
        @DisplayName("rejects a message longer than 1000 characters")
        void rejectsMessagePastEntityLimit() {
            // NotificationRequest declares @Size(max = 255), but the service does not run
            // bean validation. The entity constructor is the rule this method enforces.
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", "m".repeat(1001), NotificationType.WELCOME, null), recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Message cannot exceed 1000 characters");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("rejects a null notification type")
        void rejectsNullType() {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", "Welcome", null, null), recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Notification type is required");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("treats a whitespace reference id as missing for a linked type")
        void rejectsWhitespaceReferenceIdForLinkedType(String referenceId) {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Order placed", "Your order is in.", NotificationType.ORDER_PLACED, referenceId),
                    recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is required for ORDER_PLACED");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("rejects a whitespace reference id for a type that does not use one")
        void rejectsWhitespaceReferenceIdForUnlinkedType(String referenceId) {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", "Welcome", NotificationType.WELCOME, referenceId), recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is not allowed for WELCOME");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("rejects a linked type that has no reference id")
        void rejectsMissingReferenceId() {
            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Order placed", "Your order is in.", NotificationType.ORDER_PLACED, null), recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is required for ORDER_PLACED");
            verify(notificationRepository, never()).insertOrReuse(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("reuses the stored row when the idempotency key already exists")
        void returnsExistingDuplicate() {
            Notification existing = persisted(NotificationType.PAYMENT_SUCCESS, "pay-1");
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("PAYMENT_SUCCESS"), eq("pay-1"), eq(RECIPIENT_ID), eq("PAYMENT_SUCCESS:pay-1")))
                    .thenReturn(0);
            when(notificationRepository.findByRecipientIdAndIdempotencyKey(RECIPIENT_ID, "PAYMENT_SUCCESS:pay-1"))
                    .thenReturn(Optional.of(existing));

            NotificationResponse response = notificationService.createNotification(
                    request("Paid", "Payment received", NotificationType.PAYMENT_SUCCESS, "pay-1"), recipient);

            assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
            assertThat(response.referenceId()).isEqualTo("pay-1");
            assertThat(response.referenceType()).isEqualTo(ReferenceType.PAYMENT);
            verify(notificationRepository).insertOrReuse(
                    any(), any(), eq("PAYMENT_SUCCESS"), eq("pay-1"), eq(RECIPIENT_ID), eq("PAYMENT_SUCCESS:pay-1"));
        }

        @Test
        @DisplayName("propagates a duplicate-key failure that is not the notification business key")
        void rethrowsConstraintViolationForLinkedNotification() {
            DataIntegrityViolationException failure = new DataIntegrityViolationException("foreign key");
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("ORDER_PLACED"), eq("order-1"), eq(RECIPIENT_ID), eq("ORDER_PLACED:order-1")))
                    .thenThrow(failure);

            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Order placed", "Your order is in.", NotificationType.ORDER_PLACED, "order-1"),
                    recipient))
                    .isSameAs(failure);
            verify(notificationRepository, never()).findByRecipientIdAndIdempotencyKey(any(), any());
        }

        @Test
        @DisplayName("returns the existing welcome when the insert reports a duplicate key")
        void recoversDuplicateWhenReferenceIdIsNull() {
            Notification existing = persisted(NotificationType.WELCOME, null);
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("WELCOME"), eq(null), eq(RECIPIENT_ID), eq("WELCOME")))
                    .thenReturn(2);
            when(notificationRepository.findByRecipientIdAndIdempotencyKey(RECIPIENT_ID, "WELCOME"))
                    .thenReturn(Optional.of(existing));

            NotificationResponse response = notificationService.createNotification(
                    request("Hello", "Welcome", NotificationType.WELCOME, null), recipient);

            assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
            assertThat(response.type()).isEqualTo(NotificationType.WELCOME);
        }

        @Test
        @DisplayName("propagates a constraint violation instead of querying inside a failed transaction")
        void propagatesConstraintViolationWhenRecoveryFindsNothing() {
            DataIntegrityViolationException failure = new DataIntegrityViolationException("check constraint");
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("WELCOME"), eq(null), eq(RECIPIENT_ID), eq("WELCOME")))
                    .thenThrow(failure);

            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Hello", "Welcome", NotificationType.WELCOME, null), recipient))
                    .isSameAs(failure);
            verify(notificationRepository, never()).findByRecipientIdAndIdempotencyKey(any(), any());
        }

        @Test
        @DisplayName("retries a lock conflict in a new transaction and then returns the row")
        void retriesLockConflictThenReturnsTheRow() {
            Notification stored = stampPersisted(new Notification(
                    "Order placed", "Your order is in.", NotificationType.ORDER_PLACED,
                    "order-1", recipient, "ORDER_PLACED:order-1"));
            when(transactionTemplate.execute(any()))
                    .thenThrow(new CannotAcquireLockException("deadlock"))
                    .thenAnswer(invocation -> {
                        TransactionCallback<?> callback = invocation.getArgument(0);
                        return callback.doInTransaction(new SimpleTransactionStatus());
                    });
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("ORDER_PLACED"), eq("order-1"), eq(RECIPIENT_ID), eq("ORDER_PLACED:order-1")))
                    .thenReturn(1);
            when(notificationRepository.findByRecipientIdAndIdempotencyKey(RECIPIENT_ID, "ORDER_PLACED:order-1"))
                    .thenReturn(Optional.of(stored));

            NotificationResponse response = notificationService.createNotification(
                    request("Order placed", "Your order is in.", NotificationType.ORDER_PLACED, "order-1"),
                    recipient);

            assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
            verify(transactionTemplate, times(2)).execute(any());
        }

        @Test
        @DisplayName("propagates a database exception that is not a constraint violation")
        void propagatesUnrelatedPersistenceException() {
            when(notificationRepository.insertOrReuse(
                    any(), any(), eq("ORDER_PLACED"), eq("order-1"), eq(RECIPIENT_ID), eq("ORDER_PLACED:order-1")))
                    .thenThrow(new IllegalStateException("database unavailable"));

            assertThatThrownBy(() -> notificationService.createNotification(
                    request("Order placed", "Your order is in.", NotificationType.ORDER_PLACED, "order-1"),
                    recipient))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("database unavailable");
            verify(notificationRepository, never()).findByRecipientIdAndIdempotencyKey(any(), any());
        }
    }

    @Nested
    @DisplayName("getNotifications")
    class GetNotifications {

        @Test
        @DisplayName("returns the recipient page with converted notifications and page metadata")
        void returnsMappedPage() {
            Notification notification = persisted(NotificationType.ORDER_SHIPPED, "order-2");
            when(notificationRepository.findByRecipientId(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(notification), PageRequest.of(1, 20), 45));

            PagedResponse<NotificationResponse> page =
                    notificationService.getNotifications(RECIPIENT_ID, PageRequest.of(1, 20));

            assertThat(page.getContent()).hasSize(1);
            NotificationResponse response = page.getContent().get(0);
            assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
            assertThat(response.title()).isEqualTo("Title");
            assertThat(response.message()).isEqualTo("Message");
            assertThat(response.type()).isEqualTo(NotificationType.ORDER_SHIPPED);
            assertThat(response.referenceType()).isEqualTo(ReferenceType.ORDER);
            assertThat(response.referenceId()).isEqualTo("order-2");
            assertThat(response.read()).isFalse();
            assertThat(response.createdAt()).isEqualTo(CREATED_AT);
            assertThat(page.getPage()).isEqualTo(1);
            assertThat(page.getSize()).isEqualTo(20);
            assertThat(page.getTotalElements()).isEqualTo(45);
            assertThat(page.getTotalPages()).isEqualTo(3);
            assertThat(page.isLast()).isFalse();
        }

        @Test
        @DisplayName("returns an empty page when the recipient has no notifications")
        void returnsEmptyPage() {
            when(notificationRepository.findByRecipientId(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

            PagedResponse<NotificationResponse> page =
                    notificationService.getNotifications(RECIPIENT_ID, PageRequest.of(0, 20));

            assertThat(page.getContent()).isEmpty();
            assertThat(page.getTotalElements()).isZero();
            assertThat(page.getTotalPages()).isZero();
            assertThat(page.isLast()).isTrue();
        }

        @Test
        @DisplayName("asks the repository for this recipient with a capped newest-first page")
        void passesBoundedPageToRepository() {
            when(notificationRepository.findByRecipientId(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

            notificationService.getNotifications(RECIPIENT_ID, PageRequest.of(2, 500));

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(notificationRepository).findByRecipientId(eq(RECIPIENT_ID), pageable.capture());
            assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
            assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
            assertThat(pageable.getValue().getSort().getOrderFor("createdAt").getDirection())
                    .isEqualTo(Sort.Direction.DESC);
        }

        @Test
        @DisplayName("uses the first page of 20, newest first, when no page request is supplied")
        void usesDefaultPageWhenPageableIsNull() {
            when(notificationRepository.findByRecipientId(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

            notificationService.getNotifications(RECIPIENT_ID, null);

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(notificationRepository).findByRecipientId(eq(RECIPIENT_ID), pageable.capture());
            assertThat(pageable.getValue().getPageNumber()).isZero();
            assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
            assertThat(pageable.getValue().getSort().getOrderFor("createdAt").getDirection())
                    .isEqualTo(Sort.Direction.DESC);
        }

        @Test
        @DisplayName("keeps a sort supplied by the caller")
        void preservesCallerSort() {
            when(notificationRepository.findByRecipientId(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));
            Pageable requested = PageRequest.of(0, 20, Sort.by("title").ascending());

            notificationService.getNotifications(RECIPIENT_ID, requested);

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(notificationRepository).findByRecipientId(eq(RECIPIENT_ID), pageable.capture());
            assertThat(pageable.getValue().getSort().getOrderFor("title").getDirection())
                    .isEqualTo(Sort.Direction.ASC);
            assertThat(pageable.getValue().getSort().getOrderFor("createdAt")).isNull();
        }

        @Test
        @DisplayName("rejects a null recipient id")
        void rejectsNullRecipient() {
            assertThatThrownBy(() -> notificationService.getNotifications(null, PageRequest.of(0, 20)))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("Recipient id is required");
        }
    }

    @Nested
    @DisplayName("getUnreadNotifications")
    class GetUnreadNotifications {

        @Test
        @DisplayName("returns unread notifications for the recipient")
        void returnsUnreadPage() {
            Notification notification = persisted(NotificationType.STOCK_AVAILABLE, "book-3");
            when(notificationRepository.findByRecipientIdAndReadAtIsNull(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(notification), PageRequest.of(0, 20), 1));

            PagedResponse<NotificationResponse> page =
                    notificationService.getUnreadNotifications(RECIPIENT_ID, PageRequest.of(0, 20));

            NotificationResponse response = page.getContent().get(0);
            assertThat(response.read()).isFalse();
            assertThat(response.readAt()).isNull();
            assertThat(response.referenceType()).isEqualTo(ReferenceType.PRODUCT);
            assertThat(page.getTotalElements()).isEqualTo(1);
            assertThat(page.getPage()).isZero();
            assertThat(page.getSize()).isEqualTo(20);
            assertThat(page.isLast()).isTrue();
            verify(notificationRepository).findByRecipientIdAndReadAtIsNull(eq(RECIPIENT_ID), any(Pageable.class));
            verify(notificationRepository, never()).findByRecipientId(any(), any());
        }

        @Test
        @DisplayName("returns an empty page when every notification is read")
        void returnsEmptyPage() {
            when(notificationRepository.findByRecipientIdAndReadAtIsNull(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

            PagedResponse<NotificationResponse> page =
                    notificationService.getUnreadNotifications(RECIPIENT_ID, PageRequest.of(0, 20));

            assertThat(page.getContent()).isEmpty();
            assertThat(page.getTotalElements()).isZero();
            assertThat(page.isLast()).isTrue();
        }

        @Test
        @DisplayName("uses the first page of 20 when no page request is supplied")
        void usesDefaultPageWhenPageableIsNull() {
            when(notificationRepository.findByRecipientIdAndReadAtIsNull(eq(RECIPIENT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

            notificationService.getUnreadNotifications(RECIPIENT_ID, null);

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(notificationRepository).findByRecipientIdAndReadAtIsNull(eq(RECIPIENT_ID), pageable.capture());
            assertThat(pageable.getValue().getPageNumber()).isZero();
            assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
        }
    }

    @Nested
    @DisplayName("getUnreadCount")
    class GetUnreadCount {

        @Test
        @DisplayName("returns the unread count from the repository")
        void returnsCount() {
            when(notificationRepository.countByRecipientIdAndReadAtIsNull(RECIPIENT_ID)).thenReturn(4L);

            assertThat(notificationService.getUnreadCount(RECIPIENT_ID)).isEqualTo(4L);
            verify(notificationRepository).countByRecipientIdAndReadAtIsNull(RECIPIENT_ID);
        }

        @Test
        @DisplayName("returns zero when the recipient has no unread notifications")
        void returnsZero() {
            when(notificationRepository.countByRecipientIdAndReadAtIsNull(RECIPIENT_ID)).thenReturn(0L);

            assertThat(notificationService.getUnreadCount(RECIPIENT_ID)).isZero();
            verify(notificationRepository).countByRecipientIdAndReadAtIsNull(RECIPIENT_ID);
        }

        @Test
        @DisplayName("rejects a null recipient id")
        void rejectsNullRecipient() {
            assertThatThrownBy(() -> notificationService.getUnreadCount(null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("Recipient id is required");
            verify(notificationRepository, never()).countByRecipientIdAndReadAtIsNull(any());
        }
    }

    @Nested
    @DisplayName("markAsRead")
    class MarkAsRead {

        @Test
        @DisplayName("marks an unread notification and returns it as read")
        void marksUnreadNotification() {
            Notification notification = persisted(NotificationType.ORDER_DELIVERED, "order-9");
            when(notificationRepository.findByIdAndRecipientId(NOTIFICATION_ID, RECIPIENT_ID))
                    .thenReturn(Optional.of(notification));
            Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

            NotificationResponse response = notificationService.markAsRead(RECIPIENT_ID, NOTIFICATION_ID);

            Instant after = Instant.now().truncatedTo(ChronoUnit.MICROS);
            assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
            assertThat(response.read()).isTrue();
            assertThat(response.readAt()).isBetween(before, after);
            assertThat(response.readAt()).isEqualTo(response.readAt().truncatedTo(ChronoUnit.MICROS));
            assertThat(response.title()).isEqualTo("Title");
            assertThat(response.type()).isEqualTo(NotificationType.ORDER_DELIVERED);
            assertThat(response.referenceType()).isEqualTo(ReferenceType.ORDER);
            assertThat(notification.getReadAt()).isSameAs(response.readAt());
        }

        @Test
        @DisplayName("keeps the original read time when markAsRead is called again")
        void keepsOriginalReadTime() {
            Notification notification = persisted(NotificationType.ORDER_DELIVERED, "order-9");
            when(notificationRepository.findByIdAndRecipientId(NOTIFICATION_ID, RECIPIENT_ID))
                    .thenReturn(Optional.of(notification));

            NotificationResponse first = notificationService.markAsRead(RECIPIENT_ID, NOTIFICATION_ID);
            NotificationResponse second = notificationService.markAsRead(RECIPIENT_ID, NOTIFICATION_ID);

            assertThat(second.read()).isTrue();
            assertThat(second.readAt()).isSameAs(first.readAt());
            verify(notificationRepository, times(2))
                    .findByIdAndRecipientId(NOTIFICATION_ID, RECIPIENT_ID);
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "notification does not exist",
                "notification belongs to another recipient"
        })
        @DisplayName("returns the same not-found result for a missing or unowned notification")
        void treatsMissingAndUnownedAsNotFound(String ignoredCase) {
            // Both cases arrive as an empty ownership-scoped lookup. The service has no
            // separate query that could reveal a notification owned by someone else.
            when(notificationRepository.findByIdAndRecipientId(NOTIFICATION_ID, RECIPIENT_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> notificationService.markAsRead(RECIPIENT_ID, NOTIFICATION_ID))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasFieldOrPropertyWithValue("errorCode", "NOTIFICATION_NOT_FOUND")
                    .hasFieldOrPropertyWithValue("status", HttpStatus.NOT_FOUND);
            verify(notificationRepository).findByIdAndRecipientId(NOTIFICATION_ID, RECIPIENT_ID);
        }

        @Test
        @DisplayName("rejects a null notification id")
        void rejectsNullNotificationId() {
            assertThatThrownBy(() -> notificationService.markAsRead(RECIPIENT_ID, null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("Notification id is required");
            verify(notificationRepository, never()).findByIdAndRecipientId(any(), any());
        }
    }

    @Nested
    @DisplayName("markAllAsRead")
    class MarkAllAsRead {

        @Test
        @DisplayName("updates unread rows for the recipient and returns how many changed")
        void marksAllUnread() {
            when(notificationRepository.markAllAsRead(eq(RECIPIENT_ID), any(Instant.class))).thenReturn(3);
            Instant before = Instant.now();

            int updated = notificationService.markAllAsRead(RECIPIENT_ID);

            Instant after = Instant.now();
            assertThat(updated).isEqualTo(3);
            ArgumentCaptor<Instant> readAt = ArgumentCaptor.forClass(Instant.class);
            verify(notificationRepository).markAllAsRead(eq(RECIPIENT_ID), readAt.capture());
            assertThat(readAt.getValue()).isBetween(before, after);
        }

        @Test
        @DisplayName("returns zero and still issues the update when nothing is unread")
        void returnsZeroWhenNothingIsUnread() {
            when(notificationRepository.markAllAsRead(eq(RECIPIENT_ID), any(Instant.class))).thenReturn(0);

            assertThat(notificationService.markAllAsRead(RECIPIENT_ID)).isZero();
            verify(notificationRepository).markAllAsRead(eq(RECIPIENT_ID), any(Instant.class));
        }

        @Test
        @DisplayName("rejects a null recipient id")
        void rejectsNullRecipient() {
            assertThatThrownBy(() -> notificationService.markAllAsRead(null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("Recipient id is required");
            verify(notificationRepository, never()).markAllAsRead(any(), any());
        }
    }

    private static NotificationRequest request(
            String title, String message, NotificationType type, String referenceId) {
        return new NotificationRequest(title, message, type, referenceId);
    }

    private Notification persisted(NotificationType type, String referenceId) {
        String key = switch (type) {
            case WELCOME -> "WELCOME";
            case ORDER_RETURNED, PAYMENT_FAILED, PAYMENT_REFUNDED, STOCK_AVAILABLE -> type.name() + ":event-" + referenceId;
            case SECURITY_ALERT -> "SECURITY_ALERT:event-fixed";
            default -> type.name() + ":" + referenceId;
        };
        String reference = type == NotificationType.SECURITY_ALERT ? null : referenceId;
        return stampPersisted(new Notification("Title", "Message", type, reference, recipient, key));
    }

    /**
     * JPA would assign the id and createdAt during flush. The mock repository does not,
     * so the test stamps those fields onto the real entity before the service maps it.
     */
    private static Notification stampPersisted(Notification notification) {
        ReflectionTestUtils.setField(notification, "id", NOTIFICATION_ID);
        ReflectionTestUtils.setField(notification, "createdAt", CREATED_AT);
        return notification;
    }
}
