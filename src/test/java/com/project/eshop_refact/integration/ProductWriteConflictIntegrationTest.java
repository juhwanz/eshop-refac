package com.project.eshop_refact.integration;

import com.project.eshop_refact.domain.order.OrderRepository;
import com.project.eshop_refact.domain.order.OrderRequestIdentity;
import com.project.eshop_refact.domain.order.OrderService;
import com.project.eshop_refact.domain.product.Product;
import com.project.eshop_refact.domain.product.ProductRepository;
import com.project.eshop_refact.domain.product.ProductService;
import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.domain.user.UserRepository;
import com.project.eshop_refact.domain.user.UserRoleEnum;
import com.project.eshop_refact.integration.support.MariaDbRedisIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 상품 락 밖의 가격 변경이 주문으로 차감된 재고를 오래된 값으로 덮어쓰지 못하는지 검증합니다.
 * 격리 수준과 무관하게 낙관적 버전이 오래된 쓰기를 거부해야 합니다.
 */
@SpringBootTest
class ProductWriteConflictIntegrationTest extends MariaDbRedisIntegrationTest {

    @Autowired ProductRepository products;
    @Autowired ProductService productService;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orders;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        orders.deleteAll();
        products.deleteAll();
        users.deleteAll();
    }

    @ParameterizedTest(name = "isolation={0}")
    @ValueSource(ints = {TransactionDefinition.ISOLATION_REPEATABLE_READ, TransactionDefinition.ISOLATION_READ_COMMITTED})
    @DisplayName("주문과 겹친 오래된 가격 변경은 거부되고 재고와 가격이 모두 맞는다")
    void stalePriceUpdateCannotRevertStock(int isolation) throws Exception {
        Long productId = products.save(new Product("conflict", 10_000, 2)).getId();
        Long userId = users.save(new User("conflict@test.com", "pw", "conflict", UserRoleEnum.USER)).getId();

        TransactionTemplate priceTransaction = new TransactionTemplate(transactionManager);
        priceTransaction.setIsolationLevel(isolation);
        CountDownLatch priceRead = new CountDownLatch(1);
        CountDownLatch orderCommitted = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var stalePriceUpdate = executor.submit(() -> priceTransaction.executeWithoutResult(status -> {
                Product product = products.findById(productId).orElseThrow();
                priceRead.countDown();
                await(orderCommitted);
                product.updatePrice(20_000);
            }));

            assertThat(priceRead.await(10, TimeUnit.SECONDS)).isTrue();
            orderService.order(userId, productId, 1, OrderRequestIdentity.of("conflict", productId, 1));
            orderCommitted.countDown();

            // READ COMMITTED에서는 낙관적 버전이, MariaDB REPEATABLE READ에서는 DB의 오래된 행 쓰기 검사(1020)가
            // 먼저 거부합니다. 두 경우 모두 API에서는 409 CONCURRENT_UPDATE로 응답합니다.
            assertThatThrownBy(() -> stalePriceUpdate.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .satisfiesAnyOf(
                            failure -> assertThat(failure).isInstanceOf(OptimisticLockingFailureException.class),
                            failure -> assertThat(failure)
                                    .isInstanceOfAny(CannotAcquireLockException.class, JpaSystemException.class)
                                    .rootCause().isInstanceOfSatisfying(SQLException.class,
                                            sqlException -> assertThat(sqlException.getErrorCode()).isEqualTo(1020))
                    );
        } finally {
            orderCommitted.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        Product afterConflict = products.findById(productId).orElseThrow();
        assertThat(afterConflict.getStockQuantity()).isEqualTo(1);
        assertThat(afterConflict.getPrice()).isEqualTo(10_000);

        // 최신 상태로 다시 시도한 가격 변경은 재고를 유지한 채 성공합니다.
        productService.updateProductPrice(productId, 20_000);
        Product retried = products.findById(productId).orElseThrow();
        assertThat(retried.getStockQuantity()).isEqualTo(1);
        assertThat(retried.getPrice()).isEqualTo(20_000);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("주문 커밋 대기 시간이 초과됐습니다.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
