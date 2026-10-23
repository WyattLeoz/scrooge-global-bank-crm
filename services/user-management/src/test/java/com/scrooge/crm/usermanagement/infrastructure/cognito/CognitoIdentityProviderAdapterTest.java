package com.scrooge.crm.usermanagement.infrastructure.cognito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.credential.CredentialOperationResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.infrastructure.config.IdentityProperties;
import com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthProperties;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDisableUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDeleteSoftwareTokenRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminEnableUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminResetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUpdateUserAttributesRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUserGlobalSignOutRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AliasExistsException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ConfirmForgotPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.DeliveryMediumType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ForgotPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UnsupportedUserStateException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;

/**
 * Request mapping and failure classification for the Cognito adapter, against a mocked SDK client.
 *
 * <p><b>Not evidence of Cognito behaviour.</b> Cognito has no free local emulator, so this proves
 * what the adapter sends and how it reads each documented error (API reference, verified
 * 2026-09-15). Real user-pool evidence - invitation delivery, one-day expiry, RESEND replacing the
 * credential - is UM-026's.
 */
class CognitoIdentityProviderAdapterTest {

    @Test
    void registeredAuthenticatorActivationTargetsTheStableUserAndReadsBackActiveState() {
        when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .userAttributes(AttributeType.builder().name("sub").value("subject-1").build())
                .enabled(true).userStatus(UserStatusType.CONFIRMED).userMFASettingList("SOFTWARE_TOKEN_MFA").build());

        assertThat(adapter.activateRegisteredTotp(USER)).contains(new IdentityProfile("subject-1", true, false, true));
        var request = org.mockito.ArgumentCaptor.forClass(
                software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserMfaPreferenceRequest.class);
        verify(cognito).adminSetUserMFAPreference(request.capture());
        assertThat(request.getValue().userPoolId()).isEqualTo(POOL);
        assertThat(request.getValue().username()).isEqualTo(USER.toString());
        assertThat(request.getValue().softwareTokenMfaSettings().enabled()).isTrue();
        assertThat(request.getValue().softwareTokenMfaSettings().preferredMfa()).isTrue();
        verify(cognito).adminGetUser(any(AdminGetUserRequest.class));
    }

    @Test
    void missingAuthenticatorIsNotConvertedIntoSuccessfulEnrollment() {
        when(cognito.adminSetUserMFAPreference(any(
                software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserMfaPreferenceRequest.class)))
                .thenThrow(software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidParameterException.builder().build());
        when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .userAttributes(AttributeType.builder().name("sub").value("subject-1").build())
                .enabled(true).userStatus(UserStatusType.CONFIRMED).build());
        assertThat(adapter.activateRegisteredTotp(USER)).contains(new IdentityProfile("subject-1", true, false, false));
    }

    @Test
    void authenticatorActivationOutageIsReportedAsUnavailable() {
        when(cognito.adminSetUserMFAPreference(any(
                software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserMfaPreferenceRequest.class)))
                .thenThrow(SdkClientException.builder().message("synthetic timeout").build());
        assertThatThrownBy(() -> adapter.activateRegisteredTotp(USER)).isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.IDENTITY_PROVIDER_UNAVAILABLE);
    }

    private static final String POOL = "ap-southeast-1_TestPool";
    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String EMAIL = "ada@example.test";

    private final CognitoIdentityProviderClient cognito = mock(CognitoIdentityProviderClient.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Tracer tracer = mock(Tracer.class);
    private final Span.Builder spanBuilder = mock(Span.Builder.class);
    private final Span span = mock(Span.class);
    private final Tracer.SpanInScope scope = mock(Tracer.SpanInScope.class);
    private final CognitoIdentityProviderAdapter adapter = new CognitoIdentityProviderAdapter(
            cognito, properties(), serviceAuth(), new CognitoMetrics(meters), new CognitoTracing(tracer));

    @BeforeEach
    void configureTracing() {
        when(tracer.spanBuilder()).thenReturn(spanBuilder);
        when(spanBuilder.name(any())).thenReturn(spanBuilder);
        when(spanBuilder.kind(any())).thenReturn(spanBuilder);
        when(spanBuilder.tag(any(), any())).thenReturn(spanBuilder);
        when(spanBuilder.start()).thenReturn(span);
        when(tracer.withSpan(span)).thenReturn(scope);
    }

    private static IdentityProperties properties() {
        return new IdentityProperties(POOL, "ap-southeast-1", null, 10, Duration.ofSeconds(30), Duration.ofMinutes(15),
                5, Duration.ofMinutes(2), Duration.ofSeconds(5), false);
    }

    private static ServiceAuthProperties serviceAuth() {
        return new ServiceAuthProperties(URI.create("https://cognito-idp.ap-southeast-1.amazonaws.com/" + POOL),
                "human-web-client", "user-management/authorization.check", Map.of(
                        CallingService.CLIENT_SERVICE, "client-service", CallingService.ACCOUNT_SERVICE, "account-service",
                        CallingService.TRANSACTION_SERVICE, "transaction-service"));
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }

    private static AdminCreateUserResponse created(String subject) {
        return AdminCreateUserResponse.builder()
                .user(UserType.builder().username(USER.toString()).attributes(attribute("sub", subject)).build())
                .build();
    }

    private AdminCreateUserRequest sentCreateRequest() {
        ArgumentCaptor<AdminCreateUserRequest> captor = ArgumentCaptor.forClass(AdminCreateUserRequest.class);
        verify(cognito).adminCreateUser(captor.capture());
        return captor.getValue();
    }

    private static Map<String, String> attributes(List<AttributeType> attributes) {
        return attributes.stream().collect(Collectors.toMap(AttributeType::name, AttributeType::value));
    }

    private static CognitoIdentityProviderException serviceError(int status, String errorCode) {
        return (CognitoIdentityProviderException) CognitoIdentityProviderException.builder()
                .statusCode(status)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(errorCode).build())
                .build();
    }

    @Test
    void provisioningCreatesTheProfileUnderTheStableIdWithAVerifiedEmailAndNoPassword() {
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(created("subject-1"));

        assertThat(adapter.createUser(USER, EMAIL)).isEqualTo(IdentityCommandResult.succeeded("subject-1"));

        AdminCreateUserRequest request = sentCreateRequest();
        assertThat(request.userPoolId()).isEqualTo(POOL);
        assertThat(request.username()).isEqualTo(USER.toString());
        assertThat(attributes(request.userAttributes())).containsExactlyInAnyOrderEntriesOf(
                Map.of("email", EMAIL, "email_verified", "true"));
        assertThat(request.desiredDeliveryMediums()).containsExactly(DeliveryMediumType.EMAIL);
        // Cognito generates and delivers the temporary credential; this service never sees one.
        assertThat(request.temporaryPassword()).isNull();
        assertThat(request.messageAction()).isNull();
        // An alias held by another profile is refused, never migrated.
        assertThat(request.forceAliasCreation()).isNotEqualTo(Boolean.TRUE);
    }

    @Test
    void aProfileLeftByAnUncertainEarlierAttemptIsReconciledNotRecreated() {
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(UsernameExistsException.builder().message("exists").build());
        when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username(USER.toString()).userAttributes(attribute("sub", "subject-1")).build());

        assertThat(adapter.createUser(USER, EMAIL)).isEqualTo(IdentityCommandResult.succeeded("subject-1"));
        verify(cognito, times(1)).adminCreateUser(any(AdminCreateUserRequest.class));
    }

    @Test
    void aReconciliationReadThatFailsIsRetriedLater() {
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(UsernameExistsException.builder().message("exists").build());
        when(cognito.adminGetUser(any(AdminGetUserRequest.class)))
                .thenThrow(SdkClientException.builder().message("timeout").build());

        assertThat(adapter.createUser(USER, EMAIL))
                .isEqualTo(IdentityCommandResult.transientFailure(CognitoIdentityProviderAdapter.RECONCILE_READ_FAILED));
    }

    @Test
    void aResendAsksCognitoToReplaceTheTemporaryCredential() {
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(created("subject-1"));

        assertThat(adapter.resendInvitation(USER)).isEqualTo(IdentityCommandResult.succeeded());

        AdminCreateUserRequest request = sentCreateRequest();
        assertThat(request.username()).isEqualTo(USER.toString());
        assertThat(request.messageAction()).isEqualTo(MessageActionType.RESEND);
        assertThat(request.desiredDeliveryMediums()).containsExactly(DeliveryMediumType.EMAIL);
        assertThat(request.temporaryPassword()).isNull();
    }

    @Test
    void disableEnableAndSignOutAddressTheProfileByItsStableId() {
        assertThat(adapter.disableUser(USER)).isEqualTo(IdentityCommandResult.succeeded());
        assertThat(adapter.enableUser(USER)).isEqualTo(IdentityCommandResult.succeeded());
        assertThat(adapter.signOutEverywhere(USER)).isEqualTo(IdentityCommandResult.succeeded());

        ArgumentCaptor<AdminDisableUserRequest> disable = ArgumentCaptor.forClass(AdminDisableUserRequest.class);
        ArgumentCaptor<AdminEnableUserRequest> enable = ArgumentCaptor.forClass(AdminEnableUserRequest.class);
        ArgumentCaptor<AdminUserGlobalSignOutRequest> signOut = ArgumentCaptor.forClass(AdminUserGlobalSignOutRequest.class);
        verify(cognito).adminDisableUser(disable.capture());
        verify(cognito).adminEnableUser(enable.capture());
        verify(cognito).adminUserGlobalSignOut(signOut.capture());
        assertThat(List.of(disable.getValue().username(), enable.getValue().username(), signOut.getValue().username()))
                .containsOnly(USER.toString());
        assertThat(List.of(disable.getValue().userPoolId(), enable.getValue().userPoolId(), signOut.getValue().userPoolId()))
                .containsOnly(POOL);
    }

    @Test
    void publicPasswordResetCallsUseOnlyTheHumanClientAndStableUserId() {
        assertThat(adapter.requestPasswordReset(USER)).isEqualTo(CredentialOperationResult.succeeded());
        assertThat(adapter.confirmPasswordReset(USER, "123456", "new-password"))
                .isEqualTo(CredentialOperationResult.succeeded());

        ArgumentCaptor<ForgotPasswordRequest> request = ArgumentCaptor.forClass(ForgotPasswordRequest.class);
        ArgumentCaptor<ConfirmForgotPasswordRequest> completion = ArgumentCaptor.forClass(ConfirmForgotPasswordRequest.class);
        verify(cognito).forgotPassword(request.capture());
        verify(cognito).confirmForgotPassword(completion.capture());
        assertThat(request.getValue().clientId()).isEqualTo("human-web-client");
        assertThat(request.getValue().username()).isEqualTo(USER.toString());
        assertThat(completion.getValue().clientId()).isEqualTo("human-web-client");
        assertThat(completion.getValue().username()).isEqualTo(USER.toString());
        assertThat(completion.getValue().confirmationCode()).isEqualTo("123456");
        assertThat(completion.getValue().password()).isEqualTo("new-password");
    }

    @Test
    void anAdministratorResetAddressesTheProfileByStableIdWithoutAClientSecret() {
        assertThat(adapter.adminResetPassword(USER)).isEqualTo(IdentityCommandResult.succeeded());

        ArgumentCaptor<AdminResetUserPasswordRequest> request = ArgumentCaptor.forClass(AdminResetUserPasswordRequest.class);
        verify(cognito).adminResetUserPassword(request.capture());
        assertThat(request.getValue().userPoolId()).isEqualTo(POOL);
        assertThat(request.getValue().username()).isEqualTo(USER.toString());
    }

    @Test
    void lostTotpRecoveryDeletesOnlyTheSoftwareTokenForTheStableProfile() {
        assertThat(adapter.deleteSoftwareToken(USER)).isEqualTo(IdentityCommandResult.succeeded());

        ArgumentCaptor<AdminDeleteSoftwareTokenRequest> request =
                ArgumentCaptor.forClass(AdminDeleteSoftwareTokenRequest.class);
        verify(cognito).adminDeleteSoftwareToken(request.capture());
        assertThat(request.getValue().userPoolId()).isEqualTo(POOL);
        assertThat(request.getValue().username()).isEqualTo(USER.toString());
    }

    @Test
    void activatingAnEmailChangesTheAliasAndMarksItVerified() {
        assertThat(adapter.activateEmail(USER, EMAIL)).isEqualTo(IdentityCommandResult.succeeded());

        ArgumentCaptor<AdminUpdateUserAttributesRequest> update =
                ArgumentCaptor.forClass(AdminUpdateUserAttributesRequest.class);
        verify(cognito).adminUpdateUserAttributes(update.capture());
        assertThat(update.getValue().userPoolId()).isEqualTo(POOL);
        assertThat(update.getValue().username()).isEqualTo(USER.toString());
        assertThat(attributes(update.getValue().userAttributes()))
                .containsExactlyInAnyOrderEntriesOf(Map.of("email", EMAIL, "email_verified", "true"));
    }

    @Test
    void aMissingProfileIsReportedAndNeverRecreated() {
        when(cognito.adminDisableUser(any(AdminDisableUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().message("missing").build());
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().message("missing").build());

        assertThat(adapter.disableUser(USER)).isEqualTo(IdentityCommandResult.profileMissing());
        assertThat(adapter.resendInvitation(USER)).isEqualTo(IdentityCommandResult.profileMissing());
    }

    @Test
    void refusalsOnTheMeritsAreTerminal() {
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(AliasExistsException.builder().message("alias").build())
                .thenThrow(UnsupportedUserStateException.builder().message("confirmed").build());

        assertThat(adapter.createUser(USER, EMAIL))
                .isEqualTo(IdentityCommandResult.rejected(CognitoIdentityProviderAdapter.ALIAS_EXISTS));
        assertThat(adapter.resendInvitation(USER))
                .isEqualTo(IdentityCommandResult.rejected(CognitoIdentityProviderAdapter.UNSUPPORTED_USER_STATE));
    }

    @Test
    void throttlingServerErrorsConfigurationErrorsAndOutagesAreTransient() {
        when(cognito.adminDisableUser(any(AdminDisableUserRequest.class)))
                .thenThrow(serviceError(400, "TooManyRequestsException"))
                .thenThrow(serviceError(500, "InternalErrorException"))
                .thenThrow(NotAuthorizedException.builder().statusCode(400).message("denied").build())
                .thenThrow(SdkClientException.builder().message("connection reset").build());

        assertThat(adapter.disableUser(USER))
                .isEqualTo(IdentityCommandResult.transientFailure(CognitoIdentityProviderAdapter.PROVIDER_THROTTLED));
        assertThat(adapter.disableUser(USER))
                .isEqualTo(IdentityCommandResult.transientFailure(CognitoIdentityProviderAdapter.PROVIDER_SERVER_ERROR));
        // A misconfigured pool or permission is retried and alerted, so repaired configuration converges.
        assertThat(adapter.disableUser(USER))
                .isEqualTo(IdentityCommandResult.transientFailure(CognitoIdentityProviderAdapter.PROVIDER_CONFIGURATION_ERROR));
        assertThat(adapter.disableUser(USER))
                .isEqualTo(IdentityCommandResult.transientFailure(CognitoIdentityProviderAdapter.PROVIDER_UNREACHABLE));
    }

    @Test
    void cognitoCallsPublishBoundedSuccessAndFailureTimers() {
        adapter.disableUser(USER);
        when(cognito.adminDisableUser(any(AdminDisableUserRequest.class)))
                .thenThrow(SdkClientException.builder().message("timeout").build());

        adapter.disableUser(USER);

        assertThat(meters.find(CognitoMetrics.METRIC_NAME)
                .tags("operation", "AdminDisableUser", "outcome", "success").timer().count()).isEqualTo(1);
        assertThat(meters.find(CognitoMetrics.METRIC_NAME)
                .tags("operation", "AdminDisableUser", "outcome", "failure").timer().count()).isEqualTo(1);
    }

    @Test
    void theProfileReadReportsWhetherOnboardingHasFinishedAtCognito() {
        when(cognito.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(AdminGetUserResponse.builder().userAttributes(attribute("sub", "subject-1"))
                        .enabled(true).userStatus(UserStatusType.FORCE_CHANGE_PASSWORD).userMFASettingList(List.of()).build())
                .thenReturn(AdminGetUserResponse.builder().userAttributes(attribute("sub", "subject-1"))
                        .enabled(true).userStatus(UserStatusType.CONFIRMED).userMFASettingList("SOFTWARE_TOKEN_MFA").build());

        assertThat(adapter.findUser(USER)).contains(new IdentityProfile("subject-1", true, true, false));
        assertThat(adapter.findUser(USER)).contains(new IdentityProfile("subject-1", true, false, true));
    }

    @Test
    void theProfileReadReportsAMissingProfileAsEmptyAndAnOutageAsUnavailable() {
        when(cognito.adminGetUser(any(AdminGetUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().message("missing").build())
                .thenThrow(SdkClientException.builder().message("timeout").build());

        assertThat(adapter.findUser(USER)).isEmpty();
        assertThatThrownBy(() -> adapter.findUser(USER)).isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.IDENTITY_PROVIDER_UNAVAILABLE);
    }
}
