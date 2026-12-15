package com.project.eshop_refact.integration;

import com.project.eshop_refact.domain.user.UserDto;
import com.project.eshop_refact.domain.user.UserRepository;
import com.project.eshop_refact.domain.user.UserService;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import com.project.eshop_refact.integration.support.MariaDbRedisIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class UserSignupIntegrationTest extends MariaDbRedisIntegrationTest {

    @Autowired
    private UserService userService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void duplicateEmailDetectedDuringInsertReturnsEmailDuplication() {
        UserDto.SignupRequest request = new UserDto.SignupRequest();
        request.setEmail("signup-race@example.com");
        request.setPassword("password123!");
        request.setUsername("tester");

        TransactionTemplate firstSignup = new TransactionTemplate(transactionManager);
        firstSignup.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        TransactionTemplate competingSignup = new TransactionTemplate(transactionManager);
        competingSignup.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        BusinessException exception = assertThrows(BusinessException.class, () ->
                firstSignup.executeWithoutResult(status -> {
                    // 먼저 읽은 스냅샷에는 이후 다른 가입이 커밋한 계정이 보이지 않습니다.
                    assertThat(userRepository.findByEmail(request.getEmail())).isEmpty();
                    competingSignup.executeWithoutResult(competingStatus -> userService.signup(request));
                    assertThat(userRepository.findByEmail(request.getEmail())).isEmpty();
                    userService.signup(request);
                }));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EMAIL_DUPLICATION);
        assertThat(userRepository.findByEmail(request.getEmail())).isPresent();
    }
}
