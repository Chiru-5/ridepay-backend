package com.pm.ridepay.service;


import com.pm.ridepay.entity.Driver;
import com.pm.ridepay.entity.Payment;
import com.pm.ridepay.entity.Ride;
import com.pm.ridepay.enums.PaymentStatus;
import com.pm.ridepay.enums.RideStatus;
import com.pm.ridepay.exception.InvalidRideStateException;
import com.pm.ridepay.exception.PaymentNotFoundException;
import com.pm.ridepay.repository.PaymentRepository;
import com.pm.ridepay.repository.RideRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class PaymentMatchingServiceTest {
    @Mock private RideRepository rideRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private RideService rideService;
    @Mock private ApplicationEventPublisher eventPublisher;


    @InjectMocks private PaymentMatchingService service;

    private static final BigDecimal TWENTY = new BigDecimal("20");

    private Driver driver(long id){
        Driver d=new Driver();
        d.setId(id);
        return d;
    }

    private Ride activeRide(long id, Driver driver){
        Ride r=new Ride();
        r.setId(id);
        r.setDriver(driver);
        r.setStatus(RideStatus.ACTIVE);
        r.setCollectedAmount(BigDecimal.ZERO);
        r.setTargetAmount(new BigDecimal("80"));
        return r;
    }

    private Payment payment(long id, Driver driver, PaymentStatus status){
        Payment p=new Payment();
        p.setId(id);
        p.setDriver(driver);
        p.setAmount(TWENTY);
        p.setPaymentStatus(status);
        return p;
    }


    @Test
    @DisplayName("a repeated transaction id is ignored")
    void duplicateTransactionIsIgnored(){
        when(paymentRepository.findByGatewayTransactionId("pay_1"))
                .thenReturn(Optional.of(new Payment()));

        service.handleIncomingPayment(driver(1L), "pay_1", TWENTY, "a@upi", "a@x.com");
        verify(paymentRepository, never()).save(any(Payment.class));
        verifyNoInteractions(rideService, eventPublisher);
    }


    @Test
    @DisplayName("with no active ride the payment is parked and the driver is told")
    void paymentWithNoActiveRideIsParked(){
        service.handleIncomingPayment(driver(1L), "pay_2", TWENTY, "a@upi", "a@x.com");

        ArgumentCaptor<Payment> saved=ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(saved.capture());
        assertThat(saved.getValue().getPaymentStatus()).isEqualTo(PaymentStatus.PENDING_UNASSIGNED);
        assertThat(saved.getValue().getRide()).isNull();
        verifyNoInteractions(rideService);
    }



    @Test
    @DisplayName("if the ride filled up while waiting for the lock, the payment is parked")
    void paymentIsParkedWhenTheRideAlreadyCompleted() {
        Driver d = driver(1L);
        Ride filled = activeRide(10L, d);
        filled.setStatus(RideStatus.COMPLETED);
        when(rideRepository.findActiveRideId(1L, RideStatus.ACTIVE)).thenReturn(Optional.of(10L));
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(filled));

        service.handleIncomingPayment(d, "pay_4", TWENTY, "a@upi", "a@x.com");

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(saved.capture());
        assertThat(saved.getValue().getPaymentStatus()).isEqualTo(PaymentStatus.PENDING_UNASSIGNED);
        verifyNoInteractions(rideService);
    }


    @Test
    @DisplayName("ignoring a pending payment marks it IGNORED")
    void ignoringAPendingPayment(){
        Driver d=driver(1L);
        Payment p =payment(5L, d, PaymentStatus.PENDING_UNASSIGNED);
        when(paymentRepository.findById(5L)).thenReturn(Optional.of(p));

        service.ignorePayment(1L, 5L);

        assertThat(p.getPaymentStatus()).isEqualTo(PaymentStatus.IGNORED);
        verify(paymentRepository).save(p);
    }


    @Test
    @DisplayName("a driver cannot ignore another driver's payment")
    void cannotIgnoreSomeoneElsesPayment(){
        Payment p=payment(5L, driver(2L), PaymentStatus.PENDING_UNASSIGNED);
        when(paymentRepository.findById(5L)).thenReturn(Optional.of(p));

        assertThatThrownBy(() -> service.ignorePayment(1L, 5L))
                .isInstanceOf(PaymentNotFoundException.class);
        verify(paymentRepository, never()).save(any(Payment.class));
    }


    @Test
    @DisplayName("a payment that is already matched cannot be ignored")
    void cannotIgnoreAMatchedPayment(){
        Payment p = payment(5L, driver(1L), PaymentStatus.MATCHED);
        when(paymentRepository.findById(5L)).thenReturn(Optional.of(p));


        assertThatThrownBy(() -> service.ignorePayment(1L, 5L))
                .isInstanceOf(InvalidRideStateException.class);
        verify(paymentRepository, never()).save(any(Payment.class));
    }
}

