package com.pm.ridepay.service;


import com.pm.ridepay.dto.request.AdjustRideRequest;
import com.pm.ridepay.dto.request.StartRideRequest;
import com.pm.ridepay.dto.response.RideStatusResponse;
import com.pm.ridepay.entity.Driver;
import com.pm.ridepay.entity.Ride;
import com.pm.ridepay.enums.RideStatus;
import com.pm.ridepay.enums.VerificationStatus;
import com.pm.ridepay.exception.DriverNotVerifiedException;
import com.pm.ridepay.exception.InvalidRideStateException;
import com.pm.ridepay.exception.RideAlreadyActiveException;
import com.pm.ridepay.exception.RideNotFoundException;
import com.pm.ridepay.notification.DriverNotificationEvent;
import com.pm.ridepay.repository.DriverRepository;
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

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RideServiceTest {


    @Mock private RideRepository rideRepository;
    @Mock private DriverRepository driverRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private ApplicationEventPublisher eventPublisher;


    @InjectMocks private RideService rideService;

    private Driver driver(long id, VerificationStatus status){
        Driver d=new Driver();
        d.setId(id);
        d.setVerificationStatus(status);
        return d;
    }

    private Ride ride(long id, Driver driver, String fare, int passengers, String collected){
        Ride r=new Ride();
        r.setId(id);
        r.setDriver(driver);
        r.setFarePerPerson(new BigDecimal(fare));
        r.setPassengerCount(passengers);
        r.setTargetAmount(new BigDecimal(fare).multiply(BigDecimal.valueOf(passengers)));
        r.setCollectedAmount(new BigDecimal(collected));
        r.setStatus(RideStatus.ACTIVE);
        return r;
    }

    private StartRideRequest startRequest(){
        return new StartRideRequest(new BigDecimal("20"), 4);
    }


    // Starting a ride

    @Test
    @DisplayName("starting a ride sets the target to fare x passengers")
    void startRideCalculatesTheTarget(){
        when(driverRepository.findById(1L))
                .thenReturn(Optional.of(driver(1L, VerificationStatus.VERIFIED)));

        RideStatusResponse response=rideService.startRide(1L, startRequest());

        ArgumentCaptor<Ride> saved=ArgumentCaptor.forClass(Ride.class);
        verify(rideRepository).save(saved.capture());
        Ride ride = saved.getValue();
        assertThat(ride.getTargetAmount()).isEqualByComparingTo("80");
        assertThat(ride.getCollectedAmount()).isEqualByComparingTo("0");
        assertThat(ride.getStatus()).isEqualTo(RideStatus.ACTIVE);
        assertThat(ride.getStartedAt()).isNotNull();
        assertThat(response.getTargetAmount()).isEqualByComparingTo("80");
    }


    @Test
    @DisplayName("a driver who is not verified cannot start a ride")
    void startRideRejectsAnUnverifiedDriver(){
        when(driverRepository.findById(1L))
                .thenReturn(Optional.of(driver(1L, VerificationStatus.PENDING)));

        assertThatThrownBy(() -> rideService.startRide(1L, startRequest()))
                .isInstanceOf(DriverNotVerifiedException.class);
        verify(rideRepository, never()).save(any(Ride.class));
    }


    @Test
    @DisplayName("a second ride cannot start while one is active")
    void startRideRejectsWhenARideIsAlreadyActive(){
        when(driverRepository.findById(1L))
                .thenReturn(Optional.of(driver(1L, VerificationStatus.VERIFIED)));
        when(rideRepository.findByDriverIdAndStatus(1L, RideStatus.ACTIVE))
                .thenReturn(Optional.of(new Ride()));


        assertThatThrownBy(() -> rideService.startRide(1L, startRequest()))
                .isInstanceOf(RideAlreadyActiveException.class);
        verify(rideRepository, never()).save(any(Ride.class));
    }


//    Completion rule


    @Test
    @DisplayName("a partial payment does not complete the ride or notify")
    void partialPaymentDoesNotComplete() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "50", 2, "0");

        rideService.applyPaymentAndCheckCompletion(ride, new BigDecimal("50"));

        assertThat(ride.getCollectedAmount()).isEqualByComparingTo("50");
        assertThat(ride.getStatus()).isEqualTo(RideStatus.ACTIVE);
        assertThat(ride.getCompletedAt()).isNull();
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("reaching exactly the target completes the ride and notifies once")
    void reachingTheTargetCompletesAndNotifiesOnce() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "50", 2, "50");

        rideService.applyPaymentAndCheckCompletion(ride, new BigDecimal("50"));

        assertThat(ride.getCollectedAmount()).isEqualByComparingTo("100");
        assertThat(ride.getStatus()).isEqualTo(RideStatus.COMPLETED);
        assertThat(ride.getCompletedAt()).isNotNull();

        ArgumentCaptor<DriverNotificationEvent> event =
                ArgumentCaptor.forClass(DriverNotificationEvent.class);
        verify(eventPublisher, times(1)).publishEvent(event.capture());
        assertThat(event.getValue().driverId()).isEqualTo(1L);
        assertThat(event.getValue().body()).contains("100");
    }

    @Test
    @DisplayName("an overpayment still completes the ride")
    void overpaymentStillCompletes() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "50", 2, "0");

        rideService.applyPaymentAndCheckCompletion(ride, new BigDecimal("150"));

        assertThat(ride.getStatus()).isEqualTo(RideStatus.COMPLETED);
        assertThat(ride.getCollectedAmount()).isEqualByComparingTo("150");
        verify(eventPublisher, times(1)).publishEvent(any(DriverNotificationEvent.class));
    }


//    Manual adjustments

    @Test
    @DisplayName("an adjustment request with both options is rejected")
    void adjustRejectsBothOptions() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "20", 4, "0");
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        assertThatThrownBy(() -> rideService.adjustRide(1L, 10L, new AdjustRideRequest(1, 5L)))
                .isInstanceOf(InvalidRideStateException.class);
    }

    @Test
    @DisplayName("an adjustment request with no options is rejected")
    void adjustRejectsNoOptions() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "20", 4, "0");
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        assertThatThrownBy(() -> rideService.adjustRide(1L, 10L, new AdjustRideRequest(null, null)))
                .isInstanceOf(InvalidRideStateException.class);
    }

    @Test
    @DisplayName("adding one passenger by hand can complete the ride")
    void manualAdjustmentCanComplete() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "20", 4, "60");
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        RideStatusResponse response =
                rideService.adjustRide(1L, 10L, new AdjustRideRequest(1, null));

        assertThat(response.getStatus()).isEqualTo(RideStatus.COMPLETED);
        assertThat(response.getCollectedAmount()).isEqualByComparingTo("80");
        verify(rideRepository).save(ride);
        verify(eventPublisher, times(1)).publishEvent(any(DriverNotificationEvent.class));
    }

    @Test
    @DisplayName("a manual adjustment cannot push the total below zero")
    void manualAdjustmentCannotGoNegative() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "20", 4, "0");
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        assertThatThrownBy(() -> rideService.adjustRide(1L, 10L, new AdjustRideRequest(-1, null)))
                .isInstanceOf(InvalidRideStateException.class);
        verify(rideRepository, never()).save(any(Ride.class));
    }


//    Cancelling ride

    @Test
    @DisplayName("only an active ride can be cancelled")
    void cancelRejectsARideThatIsNotActive() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "20", 4, "80");
        ride.setStatus(RideStatus.COMPLETED);
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        assertThatThrownBy(() -> rideService.cancelRide(1L, 10L))
                .isInstanceOf(InvalidRideStateException.class);
    }

    @Test
    @DisplayName("a driver cannot cancel another driver's ride")
    void aDriverCannotCancelAnotherDriversRide() {
        Ride ride = ride(10L, driver(2L, VerificationStatus.VERIFIED), "20", 4, "0");
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        assertThatThrownBy(() -> rideService.cancelRide(1L, 10L))
                .isInstanceOf(RideNotFoundException.class);
        verify(rideRepository, never()).save(any(Ride.class));
    }


    @Test
    @DisplayName("a manual adjustment that does not reach the target sends no notification")
    void partialManualAdjustmentDoesNotNotify() {
        Ride ride = ride(10L, driver(1L, VerificationStatus.VERIFIED), "20", 4, "0");
        when(rideRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(ride));

        RideStatusResponse response =
                rideService.adjustRide(1L, 10L, new AdjustRideRequest(1, null));

        assertThat(response.getStatus()).isEqualTo(RideStatus.ACTIVE);
        verifyNoInteractions(eventPublisher);
    }
}
