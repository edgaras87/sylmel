package com.sylmel.payments.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.payments.PaymentGatewayException;
import com.sylmel.payments.PaymentSession;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;

class PaymentsServiceTest {

    private StubPaymentGateway stubGateway;
    private PaymentsService paymentsService;

    @BeforeEach
    void setUp() {
        stubGateway = new StubPaymentGateway();
        paymentsService = new PaymentsService(stubGateway);
    }

    @Test
    void initiatePaymentSessionReturnsStubSessionAndRedirectUrl() {
        PaymentSession session = paymentsService.initiatePaymentSession(UUID.randomUUID(), 3700, "EUR");

        assertThat(session.sessionId()).startsWith("psp_sess_");
        assertThat(session.redirectUrl()).isEqualTo("https://stub-psp.sylmel.local/pay/" + session.sessionId());
    }

    @Test
    void initiatePaymentSessionThrowsOnSimulatedFailureThenRecovers() {
        stubGateway.failNextInitiation("PSP timeout");

        assertThatThrownBy(() -> paymentsService.initiatePaymentSession(UUID.randomUUID(), 3700, "EUR"))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessage("PSP timeout");

        PaymentSession nextSession = paymentsService.initiatePaymentSession(UUID.randomUUID(), 3700, "EUR");
        assertThat(nextSession.sessionId()).startsWith("psp_sess_");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -100})
    void initiatePaymentSessionRejectsNonPositiveAmount(int invalidAmount) {
        assertThatThrownBy(() -> paymentsService.initiatePaymentSession(UUID.randomUUID(), invalidAmount, "EUR"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void initiatePaymentSessionRejectsBlankCurrency() {
        assertThatThrownBy(() -> paymentsService.initiatePaymentSession(UUID.randomUUID(), 1850, "   "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
