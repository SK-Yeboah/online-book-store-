package com.bookstore.controller;

import com.bookstore.dto.response.NotificationResponse;
import com.bookstore.security.UserPrincipal;
import com.bookstore.service.NotificationService;

import lombok.RequiredArgsConstructor;

import com.bookstore.dto.response.PagedResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

   

    // Retrieve authenticated user's notifications
    @GetMapping
    public ResponseEntity<PagedResponse<NotificationResponse>> getNotifications(
            @AuthenticationPrincipal UserPrincipal principal,
            @PageableDefault(
                    size = 20,
                    sort = {"createdAt", "id"},
                    direction = Sort.Direction.DESC
            ) Pageable pageable
    ) {

        Long recipientId = principal.getUser().getId();

        return ResponseEntity.ok(
                notificationService.getNotifications(
                        recipientId, pageable
                )
        );
    }


    // Retrieve authenticated user's unread notifications
    @GetMapping("/unread")
    public ResponseEntity<PagedResponse<NotificationResponse>> getUnreadNotifications(
            @AuthenticationPrincipal UserPrincipal principal,
            @PageableDefault(
                    size = 20,
                    sort = {"createdAt", "id"},
                    direction = Sort.Direction.DESC
            ) Pageable pageable
    ) {
        Long recipientId = principal.getUser().getId();
        return ResponseEntity.ok(
                notificationService.getUnreadNotifications(
                        recipientId, pageable
                )
        );
    }

    // Mark a notification as read
    @PutMapping("/{notificationId}/read")
    public ResponseEntity<NotificationResponse> markAsRead(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable Long notificationId
    ) {
        Long recipientId = principal.getUser().getId();
        return ResponseEntity.ok(
                notificationService.markAsRead(recipientId, notificationId)
        );
    }

      // Retrieve unread count for the notification badge.
      @GetMapping("/unread-count")
      public ResponseEntity<Long> getUnreadCount(
              @AuthenticationPrincipal UserPrincipal principal
      ) {
  
          return ResponseEntity.ok(
                  notificationService.getUnreadCount(
                          principal.getUser().getId()
                  )
          );
      }

      // Mark a specific notification belonging to the user as read.
    @PatchMapping("/{id}/read")
    public ResponseEntity<NotificationResponse> markAsRead(
            @PathVariable Long id,
            @AuthenticationPrincipal UserPrincipal principal
    ) {

        return ResponseEntity.ok(
                notificationService.markAsRead(
                       
                        principal.getUser().getId(),  id
                )
        );
    }

    // Mark all unread notifications belonging to the user as read.
    @PatchMapping("/read-all")
    public ResponseEntity<Integer> markAllAsRead(
            @AuthenticationPrincipal UserPrincipal principal
    ) {

        return ResponseEntity.ok(
                notificationService.markAllAsRead(
                        principal.getUser().getId()
                )
        );
    }
  

    
}
