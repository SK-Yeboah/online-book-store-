package com.bookstore.support;

import org.springframework.stereotype.Component;

import com.bookstore.repository.CartItemRepository;
import com.bookstore.repository.CartRepository;
import com.bookstore.repository.NotificationRepository;
import com.bookstore.repository.OrderItemRepository;
import com.bookstore.repository.OrderRepository;
import com.bookstore.repository.PaymentRepository;
import com.bookstore.repository.RefreshTokenRepository;
import com.bookstore.repository.UserRepository;

@Component
public class TestDatabaseCleaner {

    private final PaymentRepository paymentRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderRepository orderRepository;
    private final CartItemRepository cartItemRepository;
    private final CartRepository cartRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;

    public TestDatabaseCleaner(
            PaymentRepository paymentRepository,
            OrderItemRepository orderItemRepository,
            OrderRepository orderRepository,
            CartItemRepository cartItemRepository,
            CartRepository cartRepository,
            RefreshTokenRepository refreshTokenRepository,
            NotificationRepository notificationRepository,
            UserRepository userRepository) {
        this.paymentRepository = paymentRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderRepository = orderRepository;
        this.cartItemRepository = cartItemRepository;
        this.cartRepository = cartRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
    }

    public void resetUserRelatedTables() {
        paymentRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        cartRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        // A registration welcome can commit between these two deletes.
        // Repeat the pair so the user delete observes an empty notification table.
        for (int attempt = 0; attempt < 5; attempt++) {
            notificationRepository.deleteAll();
            try {
                userRepository.deleteAll();
                return;
            } catch (org.springframework.dao.DataIntegrityViolationException ex) {
                if (attempt == 4) {
                    throw ex;
                }
            }
        }
    }
}
