package com.scrooge.crm.usermanagement.infrastructure.cognito;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.credential.CredentialOperationResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.infrastructure.config.IdentityProperties;
import com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthProperties;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDisableUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDeleteSoftwareTokenRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminEnableUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserMfaPreferenceRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SoftwareTokenMfaSettingsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidParameterException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUserGlobalSignOutRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUpdateUserAttributesRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AliasExistsException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.DeliveryMediumType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ForgotPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ConfirmForgotPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CodeMismatchException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExpiredCodeException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminResetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.TooManyRequestsException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UnsupportedUserStateException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;

/**
 * {@link IdentityProviderPort} on Amazon Cognito user pools.
 *
 * <p>Every profile's Cognito username is the stable CRM user ID; the email is the sign-in alias.
 * Creation sets {@code email_verified=true} and no temporary password, so Cognito generates the
 * credential and delivers it itself, and never sets {@code ForceAliasCreation} - an address held by
 * another profile is refused, never migrated. Behaviour is taken from the Cognito API reference
 * (verified 2026-09-15) and proven here only against a mocked client.
 *
 * <p><b>Uncertain creation converges.</b> {@code UsernameExistsException} means an earlier attempt
 * created the profile before its outcome was recorded, so the adapter reads the existing profile's
 * subject back rather than creating another.
 *
 * <p><b>Never throws a provider exception from a command.</b> Every failure is classified into a
 * fixed code, and nothing a provider returns - message text can quote an email - reaches a log line
 * or {@code last_error}. The client is built with retries disabled, so one call is one attempt.
 */
@Component
public class CognitoIdentityProviderAdapter implements IdentityProviderPort {

    private static final Logger log = LoggerFactory.getLogger(CognitoIdentityProviderAdapter.class);

    static final String RECONCILE_READ_FAILED = "RECONCILE_READ_FAILED";
    static final String ALIAS_EXISTS = "ALIAS_EXISTS";
    static final String UNSUPPORTED_USER_STATE = "UNSUPPORTED_USER_STATE";
    static final String PROVIDER_THROTTLED = "PROVIDER_THROTTLED";
    static final String PROVIDER_SERVER_ERROR = "PROVIDER_SERVER_ERROR";
    static final String PROVIDER_CONFIGURATION_ERROR = "PROVIDER_CONFIGURATION_ERROR";
    static final String PROVIDER_UNREACHABLE = "PROVIDER_UNREACHABLE";
    static final String SUBJECT_NOT_RETURNED = "SUBJECT_NOT_RETURNED";

    private static final String SUBJECT_ATTRIBUTE = "sub";
    private static final String EMAIL_ATTRIBUTE = "email";
    private static final String EMAIL_VERIFIED_ATTRIBUTE = "email_verified";
    private static final String SOFTWARE_TOKEN_MFA = "SOFTWARE_TOKEN_MFA";

    private final CognitoIdentityProviderClient cognito;
    private final CognitoMetrics metrics;
    private final CognitoTracing tracing;
    private final String userPoolId;
    private final String humanClientId;

    public CognitoIdentityProviderAdapter(CognitoIdentityProviderClient cognito, IdentityProperties identity,
            ServiceAuthProperties serviceAuth, CognitoMetrics metrics, CognitoTracing tracing) {
        this.cognito = cognito;
        this.metrics = metrics;
        this.tracing = tracing;
        this.userPoolId = identity.userPoolId();
        this.humanClientId = serviceAuth.humanClientId();
    }

    @Override
    public IdentityCommandResult createUser(UUID userId, String email) {
        AdminCreateUserRequest request = AdminCreateUserRequest.builder()
                .userPoolId(userPoolId)
                .username(userId.toString())
                .userAttributes(attribute(EMAIL_ATTRIBUTE, email), attribute(EMAIL_VERIFIED_ATTRIBUTE, "true"))
                .desiredDeliveryMediums(DeliveryMediumType.EMAIL)
                .build();
        try {
            AdminCreateUserResponse response = call("AdminCreateUser", () -> cognito.adminCreateUser(request));
            List<AttributeType> attributes = response.user() == null ? List.of() : response.user().attributes();
            return subjectOf(attributes)
                    .map(IdentityCommandResult::succeeded)
                    // Created, but without the subject in the answer: read it back rather than guess.
                    .orElseGet(() -> reconcile(userId));
        } catch (UsernameExistsException alreadyCreated) {
            log.info("Cognito already holds the profile for user {}; reconciling its subject", userId);
            return reconcile(userId);
        } catch (SdkException failure) {
            return classify("AdminCreateUser", userId, failure);
        }
    }

    @Override
    public IdentityCommandResult resendInvitation(UUID userId) {
        AdminCreateUserRequest request = AdminCreateUserRequest.builder()
                .userPoolId(userPoolId)
                .username(userId.toString())
                .messageAction(MessageActionType.RESEND)
                .desiredDeliveryMediums(DeliveryMediumType.EMAIL)
                .build();
        try {
            call("AdminCreateUser", () -> cognito.adminCreateUser(request));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminCreateUser RESEND", userId, failure);
        }
    }

    @Override
    public IdentityCommandResult disableUser(UUID userId) {
        try {
            call("AdminDisableUser", () -> cognito.adminDisableUser(
                    AdminDisableUserRequest.builder().userPoolId(userPoolId).username(userId.toString()).build()));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminDisableUser", userId, failure);
        }
    }

    @Override
    public IdentityCommandResult enableUser(UUID userId) {
        try {
            call("AdminEnableUser", () -> cognito.adminEnableUser(
                    AdminEnableUserRequest.builder().userPoolId(userPoolId).username(userId.toString()).build()));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminEnableUser", userId, failure);
        }
    }

    @Override
    public IdentityCommandResult activateEmail(UUID userId, String email) {
        try {
            call("AdminUpdateUserAttributes", () -> cognito.adminUpdateUserAttributes(AdminUpdateUserAttributesRequest.builder()
                    .userPoolId(userPoolId)
                    .username(userId.toString())
                    .userAttributes(attribute(EMAIL_ATTRIBUTE, email), attribute(EMAIL_VERIFIED_ATTRIBUTE, "true"))
                    .build()));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminUpdateUserAttributes", userId, failure);
        }
    }

    @Override
    public IdentityCommandResult signOutEverywhere(UUID userId) {
        try {
            call("AdminUserGlobalSignOut", () -> cognito.adminUserGlobalSignOut(
                    AdminUserGlobalSignOutRequest.builder().userPoolId(userPoolId).username(userId.toString()).build()));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminUserGlobalSignOut", userId, failure);
        }
    }

    @Override
    public CredentialOperationResult setPermanentPassword(UUID userId, String newPassword) {
        try {
            call("AdminSetUserPassword", () -> cognito.adminSetUserPassword(AdminSetUserPasswordRequest.builder()
                    .userPoolId(userPoolId).username(userId.toString()).password(newPassword).permanent(true).build()));
            return CredentialOperationResult.succeeded();
        } catch (InvalidPasswordException policy) {
            return CredentialOperationResult.passwordPolicyRejected();
        } catch (SdkException failure) {
            return CredentialOperationResult.transientFailure(classify("AdminSetUserPassword", userId, failure).code());
        }
    }

    @Override
    public CredentialOperationResult requestPasswordReset(UUID userId) {
        try {
            call("ForgotPassword", () -> cognito.forgotPassword(
                    ForgotPasswordRequest.builder().clientId(humanClientId).username(userId.toString()).build()));
            return CredentialOperationResult.succeeded();
        } catch (SdkException failure) {
            // This result is deliberately collapsed to 202 by the public endpoint.
            return CredentialOperationResult.transientFailure(classify("ForgotPassword", userId, failure).code());
        }
    }

    @Override
    public CredentialOperationResult confirmPasswordReset(UUID userId, String code, String newPassword) {
        try {
            call("ConfirmForgotPassword", () -> cognito.confirmForgotPassword(
                    ConfirmForgotPasswordRequest.builder().clientId(humanClientId)
                            .username(userId.toString()).confirmationCode(code).password(newPassword).build()));
            return CredentialOperationResult.succeeded();
        } catch (InvalidPasswordException policy) {
            return CredentialOperationResult.passwordPolicyRejected();
        } catch (CodeMismatchException | ExpiredCodeException | UserNotFoundException invalid) {
            return CredentialOperationResult.resetCodeInvalid();
        } catch (SdkException failure) {
            return CredentialOperationResult.transientFailure(classify("ConfirmForgotPassword", userId, failure).code());
        }
    }

    @Override
    public IdentityCommandResult adminResetPassword(UUID userId) {
        try {
            call("AdminResetUserPassword", () -> cognito.adminResetUserPassword(
                    AdminResetUserPasswordRequest.builder().userPoolId(userPoolId).username(userId.toString()).build()));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminResetUserPassword", userId, failure);
        }
    }

    @Override
    public IdentityCommandResult deleteSoftwareToken(UUID userId) {
        try {
            call("AdminDeleteSoftwareToken", () -> cognito.adminDeleteSoftwareToken(
                    AdminDeleteSoftwareTokenRequest.builder().userPoolId(userPoolId).username(userId.toString()).build()));
            return IdentityCommandResult.succeeded();
        } catch (SdkException failure) {
            return classify("AdminDeleteSoftwareToken", userId, failure);
        }
    }

    @Override
    public Optional<IdentityProfile> findUser(UUID userId) {
        AdminGetUserResponse response;
        try {
            response = call("AdminGetUser", () -> cognito.adminGetUser(getUser(userId)));
        } catch (UserNotFoundException missing) {
            return Optional.empty();
        } catch (SdkException failure) {
            log.warn("Cognito profile read failed for user {}: {}", userId, failure.getClass().getSimpleName());
            throw new ProblemException(Problem.IDENTITY_PROVIDER_UNAVAILABLE, PROVIDER_UNREACHABLE);
        }
        String subject = subjectOf(response.userAttributes())
                .orElseThrow(() -> new ProblemException(Problem.IDENTITY_PROVIDER_UNAVAILABLE, SUBJECT_NOT_RETURNED));
        return Optional.of(new IdentityProfile(
                subject,
                Boolean.TRUE.equals(response.enabled()),
                response.userStatus() == UserStatusType.FORCE_CHANGE_PASSWORD,
                response.hasUserMFASettingList() && response.userMFASettingList().contains(SOFTWARE_TOKEN_MFA)));
    }

    private IdentityCommandResult reconcile(UUID userId) {
        try {
            return subjectOf(call("AdminGetUser", () -> cognito.adminGetUser(getUser(userId))).userAttributes())
                    .map(IdentityCommandResult::succeeded)
                    .orElseGet(() -> IdentityCommandResult.transientFailure(RECONCILE_READ_FAILED));
        } catch (SdkException failure) {
            log.warn("Cognito reconciliation read failed for user {}: {}", userId, failure.getClass().getSimpleName());
            return IdentityCommandResult.transientFailure(RECONCILE_READ_FAILED);
        }
    }

    @Override
    public Optional<IdentityProfile> activateRegisteredTotp(UUID userId) {
        try {
            call("AdminSetUserMFAPreference", () -> cognito.adminSetUserMFAPreference(
                    AdminSetUserMfaPreferenceRequest.builder()
                            .userPoolId(userPoolId).username(userId.toString())
                            .softwareTokenMfaSettings(SoftwareTokenMfaSettingsType.builder()
                                    .enabled(true).preferredMfa(true).build())
                            .build()));
        } catch (UserNotFoundException missing) {
            return Optional.empty();
        } catch (InvalidParameterException incomplete) {
            // Cognito refuses activation when no registered authenticator is available.
            // Read back rather than treating this response as proof of enrollment.
            return findUser(userId);
        } catch (SdkException failure) {
            log.warn("Cognito authenticator activation failed for user {}: {}", userId, failure.getClass().getSimpleName());
            throw new ProblemException(Problem.IDENTITY_PROVIDER_UNAVAILABLE, PROVIDER_UNREACHABLE);
        }
        return findUser(userId);
    }

    private static IdentityCommandResult classify(String operation, UUID userId, SdkException failure) {
        if (failure instanceof UserNotFoundException) {
            log.error("Cognito holds no profile for user {} on {}; it is never recreated", userId, operation);
            return IdentityCommandResult.profileMissing();
        }
        if (failure instanceof AliasExistsException) {
            log.error("Cognito refused {} for user {}: the email alias belongs to another profile", operation, userId);
            return IdentityCommandResult.rejected(ALIAS_EXISTS);
        }
        if (failure instanceof UnsupportedUserStateException) {
            log.error("Cognito refused {} for user {}: the profile is in an unsupported state", operation, userId);
            return IdentityCommandResult.rejected(UNSUPPORTED_USER_STATE);
        }
        if (failure instanceof CognitoIdentityProviderException service) {
            if (service instanceof TooManyRequestsException || service.isThrottlingException()) {
                log.warn("Cognito throttled {} for user {}", operation, userId);
                return IdentityCommandResult.transientFailure(PROVIDER_THROTTLED);
            }
            if (service.statusCode() >= 500) {
                log.warn("Cognito server error on {} for user {}: status={}", operation, userId, service.statusCode());
                return IdentityCommandResult.transientFailure(PROVIDER_SERVER_ERROR);
            }
            // A missing pool, a denied permission or an invalid parameter: retried and alerted, so a
            // repaired configuration converges instead of stranding the command.
            log.error("Cognito rejected {} for user {}: status={} code={}", operation, userId, service.statusCode(),
                    service.awsErrorDetails() == null ? null : service.awsErrorDetails().errorCode());
            return IdentityCommandResult.transientFailure(PROVIDER_CONFIGURATION_ERROR);
        }
        log.warn("Cognito unreachable on {} for user {}: {}", operation, userId, failure.getClass().getSimpleName());
        return IdentityCommandResult.transientFailure(PROVIDER_UNREACHABLE);
    }

    private AdminGetUserRequest getUser(UUID userId) {
        return AdminGetUserRequest.builder().userPoolId(userPoolId).username(userId.toString()).build();
    }

    private <T> T call(String operation, java.util.function.Supplier<T> call) {
        return tracing.record(operation, () -> metrics.record(operation, call));
    }

    private static Optional<String> subjectOf(List<AttributeType> attributes) {
        if (attributes == null) {
            return Optional.empty();
        }
        return attributes.stream()
                .filter(attribute -> SUBJECT_ATTRIBUTE.equals(attribute.name()))
                .map(AttributeType::value)
                .filter(value -> value != null && !value.isBlank())
                .findFirst();
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }
}
