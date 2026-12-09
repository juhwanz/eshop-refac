package com.project.eshop_refact.service;

import com.project.eshop_refact.domain.order.OrderService;
import com.project.eshop_refact.domain.order.OrderRequestIdentity;
import com.project.eshop_refact.domain.order.RedissonLockStockFacade;
import com.project.eshop_refact.domain.queue.WaitingQueueService;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.TimeUnit;
import java.util.Optional;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedissonLockStockFacadeTest {
    @Mock RedissonClient client;
    @Mock RLock lock;
    @Mock OrderService orders;
    @Mock WaitingQueueService queue;
    RedissonLockStockFacade facade;
    OrderRequestIdentity identity;

    @BeforeEach
    void setUp() {
        facade = new RedissonLockStockFacade(client, orders, queue);
        identity = OrderRequestIdentity.of("request-key", 2L, 1);
        ReflectionTestUtils.setField(facade, "waitTime", 10L);
        lenient().when(client.getLock("product:stock:2")).thenReturn(lock);
    }

    @Test
    void successConsumesPermissionWhileHoldingLock() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        when(queue.isAllowed(1L, 2L)).thenReturn(true);
        when(orders.order(1L, 2L, 1, identity)).thenReturn(3L);
        assertThat(facade.order(1L, 2L, 1, identity)).isEqualTo(3L);
        var sequence = inOrder(lock, orders, queue);
        sequence.verify(lock).tryLock(10, TimeUnit.SECONDS);
        sequence.verify(orders).findCompletedOrder(1L, identity);
        sequence.verify(queue).isAllowed(1L, 2L);
        sequence.verify(orders).order(1L, 2L, 1, identity);
        // 같은 사용자의 다음 주문이 남은 권한을 보지 않도록 락 해제 전에 소비합니다.
        sequence.verify(queue).removeUser(1L, 2L);
        sequence.verify(lock).isHeldByCurrentThread();
        sequence.verify(lock).unlock();
    }

    @Test
    void failurePreservesPermission() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(false);
        assertThatThrownBy(() -> facade.order(1L, 2L, 1, identity)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(orders, queue);
        verify(lock, never()).unlock();
    }

    @Test
    void interruptionRestoresFlagAndPreservesPermission() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenThrow(new InterruptedException());
        try {
            assertThatThrownBy(() -> facade.order(1L, 2L, 1, identity)).isInstanceOf(IllegalStateException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verifyNoInteractions(orders, queue);
            verify(lock, never()).unlock();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void serviceFailurePreservesPermissionWithoutUnlockingAnotherOwner() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(queue.isAllowed(1L, 2L)).thenReturn(true);
        var failure = new IllegalStateException("rollback");
        when(orders.order(1L, 2L, 1, identity)).thenThrow(failure);
        assertThatThrownBy(() -> facade.order(1L, 2L, 1, identity)).isSameAs(failure);
        verify(lock, never()).unlock();
        verify(queue, never()).removeUser(1L, 2L);
    }

    @Test
    void businessFailurePreservesPermissionForRetry() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        when(queue.isAllowed(1L, 2L)).thenReturn(true);
        when(orders.order(1L, 2L, 1, identity)).thenThrow(new BusinessException(ErrorCode.OUT_OF_STOCK));
        assertThatThrownBy(() -> facade.order(1L, 2L, 1, identity))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.OUT_OF_STOCK);
        verify(queue, never()).removeUser(1L, 2L);
        verify(lock).unlock();
    }

    @Test
    void cleanupFailuresDoNotHideCommittedOrder() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        when(queue.isAllowed(1L, 2L)).thenReturn(true);
        when(orders.order(1L, 2L, 1, identity)).thenReturn(3L);
        doThrow(new IllegalStateException("Redis unlock failure")).when(lock).unlock();
        doThrow(new IllegalStateException("Redis queue failure")).when(queue).removeUser(1L, 2L);
        assertThat(facade.order(1L, 2L, 1, identity)).isEqualTo(3L);
        verify(queue).removeUser(1L, 2L);
    }

    @Test
    void completedRetryDoesNotConsumeAQueuePermission() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        when(orders.findCompletedOrder(1L, identity)).thenReturn(Optional.of(3L));

        assertThat(facade.order(1L, 2L, 1, identity)).isEqualTo(3L);

        verifyNoInteractions(queue);
        verify(lock).unlock();
    }

    @Test
    void missingProductPermissionDoesNotConsumeAnotherPermission() throws Exception {
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        when(queue.isAllowed(1L, 2L)).thenReturn(false);

        assertThatThrownBy(() -> facade.order(1L, 2L, 1, identity))
                .isInstanceOf(BusinessException.class);

        verify(queue, never()).removeUser(1L, 2L);
        verify(lock).unlock();
    }

    @Test
    void cancellationOfUnownedOrderIsRejectedBeforeLocking() {
        when(orders.getProductIdForCancellation(3L, 1L))
                .thenThrow(new BusinessException(ErrorCode.ORDER_NOT_FOUND));
        assertThatThrownBy(() -> facade.cancelOrder(3L, 1L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ORDER_NOT_FOUND);
        verifyNoInteractions(client, lock, queue);
        verify(orders, never()).cancelOrder(3L, 1L);
    }

    @Test
    void cancellationFailurePreservesPermission() throws Exception {
        when(orders.getProductIdForCancellation(3L, 1L)).thenReturn(2L);
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(false);
        assertThatThrownBy(() -> facade.cancelOrder(3L, 1L)).isInstanceOf(BusinessException.class);
        verify(orders, never()).cancelOrder(3L, 1L);
        verify(lock, never()).unlock();
        verifyNoInteractions(queue);
    }

    @Test
    void cancellationInterruptionRestoresFlag() throws Exception {
        when(orders.getProductIdForCancellation(3L, 1L)).thenReturn(2L);
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenThrow(new InterruptedException());
        try {
            assertThatThrownBy(() -> facade.cancelOrder(3L, 1L)).isInstanceOf(IllegalStateException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(orders, never()).cancelOrder(3L, 1L);
            verify(lock, never()).unlock();
            verifyNoInteractions(queue);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void cancellationExceptionReleasesOwnedLock() throws Exception {
        when(orders.getProductIdForCancellation(3L, 1L)).thenReturn(2L);
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        var failure = new IllegalStateException("rollback");
        doThrow(failure).when(orders).cancelOrder(3L, 1L);
        assertThatThrownBy(() -> facade.cancelOrder(3L, 1L)).isSameAs(failure);
        verify(lock).unlock();
        verifyNoInteractions(queue);
    }

    @Test
    void cancellationUsesWatchdogAndDoesNotConsumePermission() throws Exception {
        when(orders.getProductIdForCancellation(3L, 1L)).thenReturn(2L);
        when(lock.tryLock(10, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        facade.cancelOrder(3L, 1L);
        verify(orders).cancelOrder(3L, 1L);
        verify(lock).unlock();
        verifyNoInteractions(queue);
    }
}
