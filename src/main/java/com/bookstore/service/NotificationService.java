package com.bookstore.service;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.dto.response.NotificationResponse;
import com.bookstore.dto.response.PagedResponse;
import com.bookstore.entity.Notification;
import com.bookstore.entity.User;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.notification.NotificationIdempotencyKeyGenerator;
import com.bookstore.repository.NotificationRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_INSERT_ATTEMPTS = 15;

    private final NotificationRepository notificationRepository;
    private final NotificationIdempotencyKeyGenerator idempotencyKeyGenerator;
    private final TransactionTemplate transactionTemplate;

    public NotificationResponse createNotification(NotificationRequest request, User recipient) {
        if (request == null) {
            throw new IllegalArgumentException("Notification request is required");
        }
        if (recipient == null || recipient.getId() == null) {
            throw new IllegalArgumentException("Recipient is required");
        }

        String idempotencyKey = idempotencyKeyGenerator.generate(request);
        Notification notification = new Notification(
                request.title(),
                request.message(),
                request.type(),
                request.referenceId(),
                recipient,
                idempotencyKey);

        // InnoDB can deadlock two inserts that race on the same unique key.
        // The victim's transaction is aborted, so the retry has to start a new one.
        // The template joins a caller transaction, which keeps an outer rollback effective.
        CannotAcquireLockException lastLockFailure = null;
        for (int attempt = 1; attempt <= MAX_INSERT_ATTEMPTS; attempt++) {
            try {
                return transactionTemplate.execute(status -> storeNotification(notification, recipient));
            } catch (CannotAcquireLockException ex) {
                lastLockFailure = ex;
                log.warn("Notification insert hit a lock conflict for recipient {} type {} attempt {}",
                        recipient.getId(), notification.getType(), attempt);
                // Spread the victims out so they do not all deadlock again on the same gap.
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(
                        2L * attempt + ThreadLocalRandom.current().nextInt(4)));
            }
        }
        throw lastLockFailure;
    }

    private NotificationResponse storeNotification(Notification notification, User recipient) {
        // ROW_COUNT() is 1 for an insert and 0 when the no-op duplicate update
        // leaves the original row untouched. A later socket publisher can branch
        // on this without reading the business payload twice.
        int affectedRows = notificationRepository.insertOrReuse(
                notification.getTitle(),
                notification.getMessage(),
                notification.getType().name(),
                notification.getReferenceId(),
                recipient.getId(),
                notification.getIdempotencyKey());
        boolean created = affectedRows == 1;

        Notification stored = notificationRepository
                .findByRecipientIdAndIdempotencyKey(recipient.getId(), notification.getIdempotencyKey())
                .orElseThrow(() -> new IllegalStateException(
                        "Notification was not visible after insert for recipient " + recipient.getId()));

        log.info("Notification {} {} for recipient {} type {}",
                stored.getId(), created ? "created" : "reused", recipient.getId(), stored.getType());
        return NotificationResponse.from(stored);
    }

    @Transactional(readOnly = true)
    public PagedResponse<NotificationResponse> getNotifications(Long recipientId, Pageable pageable) {
        
        Long id = Objects.requireNonNull(recipientId, "Recipient id is required");
        
        Page<NotificationResponse> page = notificationRepository
                .findByRecipientId(id, bounded(pageable))
                .map(NotificationResponse::from);
        return PagedResponse.of(page);
    }

    @Transactional(readOnly = true)
    public PagedResponse<NotificationResponse> getUnreadNotifications(Long recipientId, Pageable pageable) {
        Long id = Objects.requireNonNull(recipientId, "Recipient id is required");
        Page<NotificationResponse> page = notificationRepository
                .findByRecipientIdAndReadAtIsNull(id, bounded(pageable))
                .map(NotificationResponse::from);
        return PagedResponse.of(page);
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(Long recipientId) {
        Long id = Objects.requireNonNull(recipientId, "Recipient id is required");
        return notificationRepository.countByRecipientIdAndReadAtIsNull(id);
    }

    @Transactional
    public NotificationResponse markAsRead(Long recipientId, Long notificationId) {
        Long userId = Objects.requireNonNull(recipientId, "Recipient id is required");
        Long id = Objects.requireNonNull(notificationId, "Notification id is required");
        Notification notification = notificationRepository.findByIdAndRecipientId(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("notification", "id", id));
        notification.markAsRead();
        log.info("Marked notification {} read for recipient {}", id, userId);
        return NotificationResponse.from(notification);
    }

    @Transactional
    public int markAllAsRead(Long recipientId) {
        Long id = Objects.requireNonNull(recipientId, "Recipient id is required");
        int updated = notificationRepository.markAllAsRead(id, Instant.now());
        log.info("Marked {} notifications read for recipient {}", updated, id);
        return updated;
    }

    private static Pageable bounded(Pageable pageable) {
        Pageable source = pageable == null ? PageRequest.of(0, DEFAULT_PAGE_SIZE) : pageable;
        int size = Math.min(Math.max(source.getPageSize(), 1), MAX_PAGE_SIZE);
        int page = Math.max(source.getPageNumber(), 0);
        Sort sort = source.getSort().isSorted()
                ? source.getSort()
                : Sort.by(Sort.Direction.DESC, "createdAt");
        return PageRequest.of(page, size, sort);
    }
}
