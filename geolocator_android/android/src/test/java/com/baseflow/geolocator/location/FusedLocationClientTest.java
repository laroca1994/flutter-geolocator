package com.baseflow.geolocator.location;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.content.Context;
import android.content.IntentSender;
import android.location.LocationManager;
import android.os.Looper;

import com.baseflow.geolocator.errors.ErrorCallback;
import com.baseflow.geolocator.errors.ErrorCodes;
import com.google.android.gms.common.api.ResolvableApiException;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.LocationSettingsRequest;
import com.google.android.gms.location.LocationSettingsResponse;
import com.google.android.gms.location.LocationSettingsStatusCodes;
import com.google.android.gms.location.SettingsClient;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;

public class FusedLocationClientTest {
  @Mock Context mockContext;
  @Mock Activity mockActivity;
  @Mock LocationManager mockLocationManager;
  @Mock FusedLocationProviderClient mockFusedClient;
  @Mock SettingsClient mockSettingsClient;
  @Mock Task<LocationSettingsResponse> mockSettingsTask;
  @Mock ResolvableApiException mockResolvableException;
  @Mock PositionChangedCallback mockPositionChangedCallback;
  @Mock ErrorCallback mockErrorCallback;

  @Captor ArgumentCaptor<OnSuccessListener<LocationSettingsResponse>> successCaptor;
  @Captor ArgumentCaptor<OnFailureListener> failureCaptor;

  private AutoCloseable mocks;
  private MockedStatic<LocationServices> mockedLocationServices;
  private MockedStatic<LocationRequest> mockedLocationRequest;
  private MockedStatic<Looper> mockedLooper;
  private MockedConstruction<LocationSettingsRequest.Builder> mockedSettingsBuilder;
  private MockedConstruction<NmeaClient> mockedNmeaClient;

  private FusedLocationClient client;

  @Before
  public void setUp() {
    mocks = MockitoAnnotations.openMocks(this);

    LocationRequest mockLocationRequest = mock(LocationRequest.class);
    mockedLocationRequest = mockStatic(LocationRequest.class);
    mockedLocationRequest.when(LocationRequest::create).thenReturn(mockLocationRequest);
    mockedLooper = mockStatic(Looper.class);
    mockedSettingsBuilder = mockConstruction(LocationSettingsRequest.Builder.class);
    mockedNmeaClient = mockConstruction(NmeaClient.class);

    mockedLocationServices = mockStatic(LocationServices.class);
    mockedLocationServices
        .when(() -> LocationServices.getFusedLocationProviderClient(any(Context.class)))
        .thenReturn(mockFusedClient);
    mockedLocationServices
        .when(() -> LocationServices.getSettingsClient(any(Context.class)))
        .thenReturn(mockSettingsClient);

    when(mockContext.getSystemService(Context.LOCATION_SERVICE)).thenReturn(mockLocationManager);
    when(mockSettingsClient.checkLocationSettings(any())).thenReturn(mockSettingsTask);
    when(mockSettingsTask.addOnSuccessListener(any())).thenReturn(mockSettingsTask);
    when(mockSettingsTask.addOnFailureListener(any())).thenReturn(mockSettingsTask);
    when(mockResolvableException.getStatusCode())
        .thenReturn(LocationSettingsStatusCodes.RESOLUTION_REQUIRED);

    client = new FusedLocationClient(mockContext, LocationOptions.parseArguments(null));
  }

  @After
  public void tearDown() throws Exception {
    mockedNmeaClient.close();
    mockedSettingsBuilder.close();
    mockedLooper.close();
    mockedLocationRequest.close();
    mockedLocationServices.close();
    mocks.close();
  }

  // Without an activity, as in the foreground service.

  @Test
  public void unmetSettings_withoutActivity_gpsOn_requestsUpdates() {
    gpsIs(true);
    start(null);
    settingsCheckFails();

    verifyUpdatesRequested(1);
    verifyNoError();
  }

  @Test
  public void unmetSettings_withoutActivity_gpsOff_reportsDisabled() {
    gpsIs(false);
    start(null);
    settingsCheckFails();

    verifyUpdatesRequested(0);
    verifyDisabledReported();
  }

  // With an activity, where the dialog is shown.

  @Test
  public void unmetSettings_withActivity_gpsOn_requestsUpdatesAndShowsDialog() throws Exception {
    gpsIs(true);
    start(mockActivity);
    settingsCheckFails();

    dialogRequestCode();
    verifyUpdatesRequested(1);
    verifyNoError();
  }

  @Test
  public void dialogDeclined_gpsOn_keepsUpdatesWithoutError() throws Exception {
    gpsIs(true);
    start(mockActivity);
    settingsCheckFails();

    client.onActivityResult(dialogRequestCode(), Activity.RESULT_CANCELED);

    verifyUpdatesRequested(1);
    verifyNoError();
  }

  @Test
  public void dialogAccepted_gpsOn_requestsUpdatesOnlyOnce() throws Exception {
    gpsIs(true);
    start(mockActivity);
    settingsCheckFails();

    assertTrue(client.onActivityResult(dialogRequestCode(), Activity.RESULT_OK));

    verifyUpdatesRequested(1);
    verifyNoError();
  }

  @Test
  public void dialogNotShown_gpsOn_keepsUpdatesWithoutError() throws Exception {
    doThrow(new IntentSender.SendIntentException())
        .when(mockResolvableException)
        .startResolutionForResult(any(), anyInt());
    gpsIs(true);
    start(mockActivity);
    settingsCheckFails();

    verifyUpdatesRequested(1);
    verifyNoError();
  }

  @Test
  public void dialogDeclined_gpsOff_reportsDisabled() throws Exception {
    gpsIs(false);
    start(mockActivity);
    settingsCheckFails();
    verifyNoError();

    client.onActivityResult(dialogRequestCode(), Activity.RESULT_CANCELED);

    verifyUpdatesRequested(0);
    verifyDisabledReported();
  }

  @Test
  public void dialogAccepted_gpsOff_requestsUpdates() throws Exception {
    gpsIs(false);
    start(mockActivity);
    settingsCheckFails();
    verifyUpdatesRequested(0);

    assertTrue(client.onActivityResult(dialogRequestCode(), Activity.RESULT_OK));

    verifyUpdatesRequested(1);
    verifyNoError();
  }

  // Stopped before an answer arrives.

  @Test
  public void stoppedBeforeSettingsCheckSucceeds_requestsNothing() {
    start(null);
    client.stopPositionUpdates();
    settingsCheckSucceeds();

    verifyUpdatesRequested(0);
    verify(mockedNmeaClient.constructed().get(0), never()).start();
  }

  @Test
  public void stoppedBeforeSettingsCheckFails_doesNothing() throws Exception {
    gpsIs(true);
    start(mockActivity);
    client.stopPositionUpdates();
    settingsCheckFails();

    verify(mockResolvableException, never()).startResolutionForResult(any(), anyInt());
    verifyUpdatesRequested(0);
    verifyNoError();
  }

  @Test
  public void stoppedBeforeDialogAnswer_requestsNothing() throws Exception {
    gpsIs(false);
    start(mockActivity);
    settingsCheckFails();
    client.stopPositionUpdates();

    assertFalse(client.onActivityResult(dialogRequestCode(), Activity.RESULT_OK));

    verifyUpdatesRequested(0);
    verifyNoError();
  }

  @Test
  public void stop_removesRequestedUpdates() {
    gpsIs(true);
    start(null);
    settingsCheckFails();
    client.stopPositionUpdates();

    verify(mockFusedClient).removeLocationUpdates(any(LocationCallback.class));
    verify(mockedNmeaClient.constructed().get(0)).stop();
  }

  private void gpsIs(boolean enabled) {
    when(mockLocationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)).thenReturn(enabled);
  }

  private void start(Activity activity) {
    client.startPositionUpdates(activity, mockPositionChangedCallback, mockErrorCallback);
    verify(mockSettingsTask).addOnSuccessListener(successCaptor.capture());
    verify(mockSettingsTask).addOnFailureListener(failureCaptor.capture());
  }

  private void settingsCheckSucceeds() {
    successCaptor.getValue().onSuccess(null);
  }

  private void settingsCheckFails() {
    failureCaptor.getValue().onFailure(mockResolvableException);
  }

  private int dialogRequestCode() throws IntentSender.SendIntentException {
    ArgumentCaptor<Integer> requestCode = ArgumentCaptor.forClass(Integer.class);
    verify(mockResolvableException)
        .startResolutionForResult(eq(mockActivity), requestCode.capture());
    return requestCode.getValue();
  }

  private void verifyUpdatesRequested(int count) {
    verify(mockFusedClient, times(count))
        .requestLocationUpdates(
            any(LocationRequest.class), any(LocationCallback.class), (Looper) any());
  }

  private void verifyDisabledReported() {
    verify(mockErrorCallback).onError(ErrorCodes.locationServicesDisabled);
  }

  private void verifyNoError() {
    verify(mockErrorCallback, never()).onError(any());
  }
}
