package ch.threema.domain.protocol.api;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber;

import ch.threema.base.crypto.KeyPair;
import ch.threema.base.crypto.NaCl;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import ch.threema.base.ThreemaException;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;
import static ch.threema.common.HashKt.sha256;
import static org.json.JSONObject.NULL;

import ch.threema.common.Base64;
import ch.threema.domain.protocol.ChallengeResponseHelper;
import ch.threema.domain.protocol.ServerAddressProvider;
import ch.threema.domain.protocol.Version;
import ch.threema.domain.protocol.api.work.WorkContact;
import ch.threema.domain.protocol.api.work.WorkData;
import ch.threema.domain.protocol.api.work.WorkDirectory;
import ch.threema.domain.protocol.api.work.WorkDirectoryCategory;
import ch.threema.domain.protocol.api.work.WorkDirectoryContact;
import ch.threema.domain.protocol.api.work.WorkDirectoryFilter;
import ch.threema.domain.protocol.api.work.WorkDirectorySettings;
import ch.threema.domain.protocol.api.work.WorkMDMSettings;
import ch.threema.domain.protocol.api.work.WorkOrganization;
import ch.threema.domain.stores.IdentityStore;
import ch.threema.domain.stores.OnPremApiAuthTokenStore;
import okhttp3.OkHttpClient;

/**
 * Fetches data and executes commands on the Threema API (such as creating a new identity, fetching
 * public keys for a given identity, linking e-mail addresses and mobile phone numbers, etc.).
 * <p>
 * All calls run synchronously; if necessary the caller should dispatch a separate thread.
 */
public class APIConnector {

    private static final Logger logger = getThreemaLogger("APIConnector");

    private static final String JSON_KEY_JOB_TITLE = "jobTitle";
    private static final String JSON_KEY_DEPARTMENT = "department";
    private static final String JSON_KEY_AVAILABILITY = "availability";
    private static final String JSON_KEY_TIME = "time";

    private static final String JSON_KEY_SUCCESS = "success";
    private static final String JSON_KEY_ERROR = "error";

    // HMAC-SHA256 keys for contact matching
    private static final byte[] EMAIL_HMAC_KEY = new byte[]{(byte) 0x30, (byte) 0xa5, (byte) 0x50
        , (byte) 0x0f, (byte) 0xed, (byte) 0x97, (byte) 0x01, (byte) 0xfa, (byte) 0x6d,
        (byte) 0xef, (byte) 0xdb, (byte) 0x61, (byte) 0x08, (byte) 0x41, (byte) 0x90,
        (byte) 0x0f, (byte) 0xeb, (byte) 0xb8, (byte) 0xe4, (byte) 0x30, (byte) 0x88,
        (byte) 0x1f, (byte) 0x7a, (byte) 0xd8, (byte) 0x16, (byte) 0x82, (byte) 0x62,
        (byte) 0x64, (byte) 0xec, (byte) 0x09, (byte) 0xba, (byte) 0xd7};
    private static final byte[] MOBILENO_HMAC_KEY = new byte[]{(byte) 0x85, (byte) 0xad,
        (byte) 0xf8, (byte) 0x22, (byte) 0x69, (byte) 0x53, (byte) 0xf3, (byte) 0xd9,
        (byte) 0x6c, (byte) 0xfd, (byte) 0x5d, (byte) 0x09, (byte) 0xbf, (byte) 0x29,
        (byte) 0x55, (byte) 0x5e, (byte) 0xb9, (byte) 0x55, (byte) 0xfc, (byte) 0xd8,
        (byte) 0xaa, (byte) 0x5e, (byte) 0xc4, (byte) 0xf9, (byte) 0xfc, (byte) 0xd8,
        (byte) 0x69, (byte) 0xe2, (byte) 0x58, (byte) 0x37, (byte) 0x07, (byte) 0x23};

    private final boolean isWork;

    @NonNull
    private final Version version;
    @NonNull
    private final ServerAddressProvider serverAddressProvider;
    @NonNull
    private final ChallengeResponseHelper challengeResponseHelper;
    @NonNull
    private final HttpRequester httpRequester;

    public APIConnector(
        @NonNull ServerAddressProvider serverAddressProvider,
        @NonNull ChallengeResponseHelper challengeResponseHelper,
        boolean isWork,
        @NonNull OkHttpClient okHttpClient,
        @NonNull Version version,
        @Nullable String language,
        @Nullable APIAuthenticator authenticator
    ) {
        this(
            serverAddressProvider,
            challengeResponseHelper,
            isWork,
            new HttpRequester(okHttpClient, authenticator, language, version),
            version
        );
    }

    protected APIConnector(
        @NonNull ServerAddressProvider serverAddressProvider,
        @NonNull ChallengeResponseHelper challengeResponseHelper,
        boolean isWork,
        @NonNull HttpRequester httpRequester,
        @NonNull Version version
    ) {
        this.version = version;
        this.serverAddressProvider = serverAddressProvider;
        this.challengeResponseHelper = challengeResponseHelper;
        this.isWork = isWork;
        this.httpRequester = httpRequester;
    }

    /**
     * Create a new identity and store it in the given identity store.
     *
     * @param identityStore the store for the new identity
     * @param seed          additional random data to be used for key generation
     * @param requestData   licensing requestData based on build flavor (hms, google or serial)
     */
    public void createIdentity(
        IdentityStore identityStore,
        byte[] seed,
        @NonNull CreateIdentityRequestDataInterface requestData
    ) throws Exception {
        String url = getServerUrl("identity/create");

        // Seed available?
        byte[] hashedSeed = null;
        if (seed != null) {
            // Hash the seed to ensure it is unbiased and has the right length
            hashedSeed = sha256(seed);
        }
        // Generate new key pair and store
        logger.debug("Generating new key pair");
        final @NonNull KeyPair keypair = NaCl.generateKeypair(hashedSeed);

        // Phase 1: send public key to server
        logger.debug("Sending public key to server");
        JSONObject p1Body = new JSONObject();
        p1Body.put("publicKey", Base64.encode(keypair.publicKey));

        String p1ResultString = this.postJson(url, p1Body);
        JSONObject p1Result = new JSONObject(p1ResultString);

        String tokenString = p1Result.getString("token");

        byte[] token = Base64.decode(tokenString);
        byte[] tokenRespKeyPub = Base64.decode(p1Result.getString("tokenRespKeyPub"));

        logger.debug("Got token from server; sending response");

        // Phase 2: create token authenticator and send response to server
        byte[] sharedSecret = new NaCl(keypair.privateKey, tokenRespKeyPub).sharedSecret;
        byte[] response;
        try {
            response = challengeResponseHelper.calculateResponse(sharedSecret, token);
        } catch (IllegalArgumentException e) {
            throw new ThreemaException("Failed to calculate challenge response", e);
        }

        JSONObject p2Body = requestData.createIdentityRequestDataJSON();
        p2Body.put("publicKey", Base64.encode(keypair.publicKey));
        p2Body.put("token", tokenString);
        p2Body.put("response", Base64.encode(response));

        String p2ResultString = this.postJson(url, p2Body);
        JSONObject p2Result = new JSONObject(p2ResultString);

        boolean success = p2Result.getBoolean(JSON_KEY_SUCCESS);
        if (!success) {
            // Create identity phase 2 not successful; error
            throw new ThreemaException("TA001: " + p2Result.getString(JSON_KEY_ERROR));
        }

        String identity = p2Result.getString("identity");
        String serverGroup = p2Result.getString("serverGroup");

        logger.info("New identity: {}, server group: {}", identity, serverGroup);

        identityStore.storeIdentity(identity, serverGroup, keypair.privateKey);
    }

    /**
     * Fetch identity-related information (public key) for a given identity.
     *
     * @param identity the desired identity
     * @return information related to identity
     * @throws ThreemaException if the server url cannot be fetched on onprem builds
     * @throws IOException      on http or network error
     */
    public FetchIdentityResult fetchIdentity(String identity) throws ThreemaException,
        IOException {
        try {
            String responseStr = doGet(getServerUrl("identity/" + identity));
            JSONObject jsonResponse = new JSONObject(responseStr);

            FetchIdentityResult result = new FetchIdentityResult();
            result.publicKey = Base64.decode(jsonResponse.getString("publicKey"));
            result.featureLevel = jsonResponse.optInt("featureLevel");
            if (!jsonResponse.has("featureMask")) {
                logger.warn("Identity fetch response for {} did not contain a feature mask", identity);
            }
            result.featureMask = jsonResponse.optInt("featureMask");
            result.identity = jsonResponse.getString("identity");
            result.state = jsonResponse.optInt("state");
            result.type = jsonResponse.optInt("type");
            return result;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * Fetch identity-related information for given identities.
     *
     * @param identities the desired identities
     * @return array list of information related to identity
     * @throws ThreemaException         if the server url cannot be fetched on onprem builds
     * @throws IllegalArgumentException if the argument is null or empty
     * @throws IOException              on API or network error
     */
    public List<FetchIdentityResult> fetchIdentities(@NonNull List<String> identities) throws ThreemaException, IOException {
        if (identities.isEmpty()) {
            return Collections.emptyList();
        }

        try {
            JSONObject postObject = new JSONObject();
            postObject.put("identities", new JSONArray(identities));
            String postResponse = this.postJson(getServerUrl("identity/fetch_bulk"), postObject);

            JSONObject resultObject = new JSONObject(postResponse);
            JSONArray resultArray = resultObject.getJSONArray("identities");

            List<FetchIdentityResult> fetchIdentityResults = new ArrayList<>();
            for (int i = 0; i < resultArray.length(); i++) {
                JSONObject jsonResponse = resultArray.getJSONObject(i);
                FetchIdentityResult fetchIdentityResult = new FetchIdentityResult();
                fetchIdentityResult.publicKey = Base64.decode(jsonResponse.getString("publicKey"));
                fetchIdentityResult.featureLevel = jsonResponse.optInt("featureLevel");
                fetchIdentityResult.featureMask = jsonResponse.optInt("featureMask");
                fetchIdentityResult.identity = jsonResponse.getString("identity");
                fetchIdentityResult.state = jsonResponse.optInt("state");
                fetchIdentityResult.type = jsonResponse.optInt("type");
                if (!jsonResponse.has("featureMask")) {
                    logger.warn("Identity fetch response did not contain a feature mask for identity {}", fetchIdentityResult.identity);
                }


                fetchIdentityResults.add(fetchIdentityResult);
            }
            return fetchIdentityResults;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * Fetch private identity-related information (server group, linked e-mail/mobile number).
     *
     * @param identityStore the identity store to use
     * @return fetched private identity information
     */
    // TODO(ANDR-4067): This should not depend on `IdentityStore`, and instead only request the identity and a calcSharedSecret function
    public FetchIdentityPrivateResult fetchIdentityPrivate(IdentityStore identityStore) throws Exception {

        String url = getServerUrl("identity/fetch_priv");

        // Phase 1: send identity
        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("appVariant", isWork ? "work" : "consumer");

        logger.debug("Fetch identity private phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Fetch identity private phase 1: response from server: {}", p1Result);

        if (p1Result.has(JSON_KEY_SUCCESS) && !p1Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new FetchIdentityException(p1Result.getString(JSON_KEY_ERROR));
        }

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("Fetch identity private: sending to server: {}", request);
        JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Fetch identity private: response from server: {}", p2Result);

        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new FetchIdentityException(p2Result.getString(JSON_KEY_ERROR));
        }

        FetchIdentityPrivateResult result = new FetchIdentityPrivateResult();
        result.serverGroup = p2Result.getString("serverGroup");
        if (p2Result.has("email")) {
            result.email = p2Result.getString("email");
        }
        if (p2Result.has("mobileNo")) {
            result.mobileNo = p2Result.getString("mobileNo");
        }
        return result;
    }

    /**
     * Link an e-mail address with the identity from the given store. The user gets a verification
     * e-mail with a link. {@link #linkEmailCheckStatus(String, IdentityStore)} should be
     * called to check whether the user has already confirmed.
     * <p>
     * To unlink, pass an empty string as the e-mail address. In that case, checking status is not
     * necessary as the unlink operation does not need e-mail verification.
     *
     * @param email         e-mail address to be linked, or empty string to unlink
     * @param language      language for confirmation e-mail, ISO-639-1 (e.g. "de", "en", "fr")
     * @param identityStore identity store for authentication of request
     * @return true if e-mail address is accepted for verification, false if already linked
     * @throws LinkEmailException if the server reports an error (should be displayed to the user
     *                            verbatim)
     * @throws Exception          if a network error occurs
     */
    public boolean linkEmail(String email, String language, IdentityStore identityStore) throws LinkEmailException, Exception {

        String url = getServerUrl("identity/link_email");

        // Phase 1: send identity and e-mail
        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("email", email);
        request.put("lang", language);

        logger.debug("Link e-mail phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Link e-mail phase 1: response from server: {}", p1Result);

        if (!p1Result.has("linked")) {
            throw new LinkEmailException(p1Result.getString(JSON_KEY_ERROR));
        }

        if (p1Result.getBoolean("linked")) {
            return false; // Already linked
        }

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("Link e-mail phase 2: sending to server: {}", request);
        JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Link e-mail phase 2: response from server: {}", p2Result);

        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new LinkEmailException(p2Result.getString(JSON_KEY_ERROR));
        }

        return true;
    }

    /**
     * Check whether a given e-mail address is already linked to the identity (i.e. the user has
     * confirmed the verification mail).
     *
     * @param email         e-mail address to be linked
     * @param identityStore identity store for authentication of request
     * @return e-mail address linked true/false
     * @throws Exception if a network error occurs
     */
    public boolean linkEmailCheckStatus(String email, IdentityStore identityStore) throws Exception {
        String url = getServerUrl("identity/link_email");

        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("email", email);

        logger.debug("Link e-mail check: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Link e-mail check: response from server: {}", p1Result);

        return p1Result.getBoolean("linked");
    }

    /**
     * Link a mobile phone number with the identity from the given store. The user gets a
     * verification code via SMS; this code should be passed to
     * {@link #linkMobileNoVerify(String, String)} along with the verification ID returned by this
     * method to complete the operation.
     * <p>
     * To unlink, pass an empty string as the mobile number.
     *
     * @param mobileNo      mobile phone number in E.164 format without + (e.g. 41791234567)
     * @param language      language for SMS text, ISO-639-1 (e.g. "de", "en", "fr")
     * @param identityStore identity store for authentication of request
     * @return verification ID that should be passed to {@link #linkMobileNoVerify(String, String)},
     * or null if verification is already complete
     * @throws LinkMobileNoException if the server reports an error (should be displayed to the user
     *                               verbatim)
     * @throws Exception             if a network error occurs
     */
    public String linkMobileNo(String mobileNo, String language,
                               IdentityStore identityStore) throws LinkMobileNoException
        , Exception {
        return this.linkMobileNo(mobileNo, language, identityStore, null);
    }

    /**
     * Link a mobile phone number with the identity from the given store. The user gets a
     * verification code via SMS; this code should be passed to
     * {@link #linkMobileNoVerify(String, String)} along with the verification ID returned by this
     * method to complete the operation.
     * <p>
     * To unlink, pass an empty string as the mobile number.
     *
     * @param mobileNo      mobile phone number in E.164 format without + (e.g. 41791234567)
     * @param language      language for SMS text, ISO-639-1 (e.g. "de", "en", "fr")
     * @param identityStore identity store for authentication of request
     * @param urlScheme     optional parameter (url schema of the verification link)
     * @return verification ID that should be passed to {@link #linkMobileNoVerify(String, String)},
     * or null if verification is already complete
     * @throws LinkMobileNoException if the server reports an error (should be displayed to the user
     *                               verbatim)
     * @throws Exception             if a network error occurs
     */
    public String linkMobileNo(String mobileNo, String language,
                               IdentityStore identityStore, String urlScheme) throws LinkMobileNoException, Exception {
        String url = getServerUrl("identity/link_mobileno");

        // Phase 1: send identity and mobile no
        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("mobileNo", mobileNo);
        request.put("lang", language);
        request.put("httpsUrl", true);
        if (urlScheme != null && !urlScheme.isEmpty()) {
            request.put("urlScheme", true);
        }

        logger.debug("Link mobile number phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Link mobile number phase 1: response from server: {}", p1Result);

        if (!p1Result.has("linked")) {
            throw new LinkMobileNoException(p1Result.getString(JSON_KEY_ERROR));
        }

        if (p1Result.getBoolean("linked")) {
            return null; // Already linked
        }

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("Link mobile number phase 2: sending to server: {}", request);
        JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Link mobile number phase 2: response from server: {}", p2Result);

        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new LinkMobileNoException(p2Result.getString(JSON_KEY_ERROR));
        }

        if (!mobileNo.isEmpty()) {
            return p2Result.getString("verificationId");
        } else {
            return null;
        }
    }

    /**
     * Complete verification of mobile number link.
     *
     * @param verificationId the verification ID returned by
     *                       {@link #linkMobileNo(String, String, IdentityStore)}
     * @param code           the SMS code
     * @throws LinkMobileNoException if the server reports an error, e.g. wrong code or too many
     *                               attempts (should be displayed to the user verbatim)
     * @throws Exception             if a network error occurs
     */
    public void linkMobileNoVerify(String verificationId, String code) throws LinkMobileNoException, Exception {
        String url = getServerUrl("identity/link_mobileno");

        JSONObject request = new JSONObject();
        request.put("verificationId", verificationId);
        request.put("code", code);

        JSONObject result = new JSONObject(this.postJson(url, request));

        if (!result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new LinkMobileNoException(result.getString(JSON_KEY_ERROR));
        }
    }

    /**
     * Trigger a phone call for the given verification ID. This should only be done if the SMS
     * doesn't arrive in a normal amount of time (e.g. 10 minutes). The verification code will be
     * read to the user twice, and {@link #linkMobileNoVerify(String, String)} should then be called
     * with the code.
     *
     * @param verificationId verification ID returned from
     *                       {@link #linkMobileNo(String, String, IdentityStore)}
     * @throws LinkMobileNoException if the server reports an error, e.g. unable to call the
     *                               destination, already called etc. (should be displayed to the
     *                               user verbatim)
     * @throws Exception             if a network error occurs
     */
    public void linkMobileNoCall(String verificationId) throws LinkMobileNoException, Exception {
        String url = getServerUrl("identity/link_mobileno_call");

        JSONObject request = new JSONObject();
        request.put("verificationId", verificationId);

        JSONObject result = new JSONObject(this.postJson(url, request));

        if (!result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new LinkMobileNoException(result.getString(JSON_KEY_ERROR));
        }
    }

    /**
     * Find identities that have been linked with the given e-mail addresses and/or mobile phone
     * numbers. The mobile phone numbers can be provided in national or international format, as
     * they will be automatically passed through libphonenumber (which also takes care of spaces,
     * brackets etc.).
     * <p>
     * The server also returns its desired check interval to the {@code APIConnector} object during
     * this call. This is important so that the server can request longer intervals from its clients
     * during periods of heavy traffic or temporary capacity problems.
     *
     * @param emailAddresses  the set of e-mail addresses that will be checked
     * @param phoneNumbers    the set of phone numbers that will be checked
     * @param userCountry     the user's home country (for correct interpretation of national phone
     *                        numbers), ISO 3166-1, e.g. "CH" (or null to disable normalization)
     * @param includeInactive if true, inactive IDs will be included in the results also
     * @param identityStore   identity store to use for obtaining match token
     * @param matchTokenStore for storing match token for reuse
     * @return map of found identities (key = identity). The value objects from the {@code emailAddresses}
     * and {@code mobileNos} parameters will be contained in the {@code MatchIdentityResult}.
     */
    public Map<String, MatchIdentityResult> matchIdentities(
        @NonNull Set<String> emailAddresses,
        @NonNull Set<String> phoneNumbers,
        @Nullable String userCountry,
        boolean includeInactive,
        @NonNull IdentityStore identityStore,
        @Nullable IdentityMatchTokenStore matchTokenStore
    ) throws Exception {
        // Normalize and hash e-mail addresses
        Map<String, String> emailHashes = new HashMap<>();

        Mac emailMac = Mac.getInstance("HmacSHA256");
        emailMac.init(new SecretKeySpec(EMAIL_HMAC_KEY, "HmacSHA256"));

        for (String emailAddress : emailAddresses) {
            String normalizedEmail = emailAddress.toLowerCase().trim();
            byte[] emailHash =
                emailMac.doFinal(normalizedEmail.getBytes(StandardCharsets.US_ASCII));
            emailHashes.put(Base64.encode(emailHash), emailAddress);

            // Gmail address? If so, hash with the other domain as well
            String normalizedEmailAlt = null;
            if (normalizedEmail.endsWith("@gmail.com")) {
                normalizedEmailAlt = normalizedEmail.replace("@gmail.com", "@googlemail.com");
            } else if (normalizedEmail.endsWith("@googlemail.com")) {
                normalizedEmailAlt = normalizedEmail.replace("@googlemail.com", "@gmail.com");
            }

            if (normalizedEmailAlt != null) {
                byte[] emailHashAlt =
                    emailMac.doFinal(normalizedEmailAlt.getBytes(StandardCharsets.US_ASCII));
                emailHashes.put(Base64.encode(emailHashAlt), emailAddress);
            }
        }

        // Normalize and hash phone numbers
        Map<String, String> mobileNoHashes = new HashMap<>();

        Mac mobileNoMac = Mac.getInstance("HmacSHA256");
        mobileNoMac.init(new SecretKeySpec(MOBILENO_HMAC_KEY, "HmacSHA256"));
        PhoneNumberUtil phoneNumberUtil = null;

        if (userCountry != null) {
            phoneNumberUtil = PhoneNumberUtil.getInstance();
        }

        for (String phoneNumberString : phoneNumbers) {
            try {
                String normalizedMobileNo;
                if (phoneNumberUtil != null) {
                    Phonenumber.PhoneNumber phoneNumber = phoneNumberUtil.parse(phoneNumberString, userCountry);
                    String normalizedMobileNoWithPlus = phoneNumberUtil.format(phoneNumber, PhoneNumberUtil.PhoneNumberFormat.E164);
                    normalizedMobileNo = normalizedMobileNoWithPlus.replace("+", "");
                } else {
                    normalizedMobileNo = phoneNumberString.replaceAll("[^0-9]", "");
                }

                byte[] mobileNoHash = mobileNoMac.doFinal(normalizedMobileNo.getBytes(StandardCharsets.US_ASCII));
                mobileNoHashes.put(Base64.encode(mobileNoHash), phoneNumberString);
            } catch (NumberParseException e) {
                // Skip/ignore this number
                logger.debug("Failed to parse phone number '{}': {}", phoneNumbers, e.getMessage());
            }
        }

        return matchIdentitiesHashed(emailHashes, mobileNoHashes, includeInactive, identityStore, matchTokenStore);
    }

    public Map<String, MatchIdentityResult> matchIdentitiesHashed(
        @NonNull Map<String, String> emailHashes,
        @NonNull Map<String, String> mobileNoHashes,
        boolean includeInactive,
        @Nullable IdentityStore identityStore,
        @Nullable IdentityMatchTokenStore matchTokenStore
    ) throws Exception {
        String matchToken = obtainMatchToken(identityStore, matchTokenStore, false);
        try {
            return matchIdentitiesHashedToken(emailHashes, mobileNoHashes, includeInactive,
                matchToken);
        } catch (InterruptedException e) {
            // The request was interrupted, e.g. because the surrounding sync was canceled. Do not retry.
            throw e;
        } catch (Exception e) {
            // Match token may be invalid/expired, refresh and try again
            logger.debug("Match failed", e);
            matchToken = obtainMatchToken(identityStore, matchTokenStore, true);
            return matchIdentitiesHashedToken(emailHashes, mobileNoHashes, includeInactive,
                matchToken);
        }
    }

    private Map<String, MatchIdentityResult> matchIdentitiesHashedToken(
        @NonNull Map<String, String> emailHashes,
        @NonNull Map<String, String> mobileNoHashes,
        boolean includeInactive,
        String matchToken
    ) throws Exception {
        String url = getServerUrl("identity/match");

        // Send hashes to server
        JSONObject request = new JSONObject();
        if (matchToken != null) {
            request.put("matchToken", matchToken);
        }
        request.put("emailHashes", new JSONArray(emailHashes.keySet()));
        request.put("mobileNoHashes", new JSONArray(mobileNoHashes.keySet()));
        if (includeInactive) {
            request.put("includeInactive", Boolean.TRUE);
        }

        logger.debug("Match identities: sending to server: {}", request);

        JSONObject result = new JSONObject(postJson(url, request));
        logger.debug("Match identities: response from server: {}", result);

        int matchCheckInterval = result.getInt("checkInterval");
        logger.debug("Server requested check interval of {} seconds", matchCheckInterval);

        JSONArray identities = result.getJSONArray("identities");

        Map<String, MatchIdentityResult> returnMap = new HashMap<>(identities.length());

        for (int i = 0; i < identities.length(); i++) {
            JSONObject identity = identities.getJSONObject(i);

            MatchIdentityResult resultId = new MatchIdentityResult(Base64.decode(identity.getString("publicKey")));
            if (identity.has("emailHash")) {
                resultId.emailAddress = emailHashes.get(identity.getString("emailHash"));
            }
            if (identity.has("mobileNoHash")) {
                resultId.phoneNumber = mobileNoHashes.get(identity.getString("mobileNoHash"));
            }

            returnMap.put(identity.getString("identity"), resultId);
        }

        return returnMap;
    }

    /**
     * Obtain a match token, used to authenticate "match identites" requests.
     *
     * @param identityStore   Obtain a match token for the identity stored in this identity store.
     * @param matchTokenStore Optional cache used to store match tokens after lookup.
     * @param forceRefresh    If set to true, then a match token will always be re-fetched. The
     *                        `matchTokenStore` cache will be ignored.
     * @return The match token as string
     */
    private String obtainMatchToken(
        @Nullable IdentityStore identityStore,
        @Nullable IdentityMatchTokenStore matchTokenStore,
        boolean forceRefresh
    ) throws Exception {
        if (identityStore == null || identityStore.getIdentityString() == null || identityStore.getIdentityString().isEmpty()) {
            return null;
        }

        // Cached token?
        String token = null;
        if (!forceRefresh && matchTokenStore != null) {
            token = matchTokenStore.getToken();
        }
        if (token != null) {
            return token;
        }

        final String url = getServerUrl("identity/match_token");

        // Phase 1: Send identity
        final JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        logger.debug("Fetch match token phase 1: sending to server: {}", request);
        final JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Fetch match token phase 1: response from server: {}", p1Result);
        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: Send token response
        logger.debug("Fetch match token: sending to server: {}", request);
        final JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Fetch match token: response from server: {}", p2Result);
        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new ThreemaException(p2Result.getString(JSON_KEY_ERROR));
        }
        token = p2Result.getString("matchToken");

        // Store token in token store
        if (matchTokenStore != null) {
            matchTokenStore.setToken(token);
        }

        return token;
    }

    /**
     * Obtain an authentication token (for OnPrem only).
     *
     * @param authTokenStore the token store to use for caching the token
     * @param forceRefresh   if true, a new token is always requested even if one is currently
     *                       cached
     * @return The authentication token
     */
    public String obtainAuthToken(
        @Nullable OnPremApiAuthTokenStore authTokenStore,
        boolean forceRefresh
    ) throws JSONException, IOException, ThreemaException {
        String token = null;
        if (authTokenStore != null) {
            token = authTokenStore.getToken();
        }
        if (token != null && !forceRefresh) {
            return token;
        }

        String url = getServerUrl("auth_token");
        JSONObject result = new JSONObject(doGet(url));
        token = result.getString("authToken");
        if (authTokenStore != null) {
            authTokenStore.setToken(token);
        }

        return token;
    }

    public @NonNull SfuToken obtainSfuToken(@NonNull IdentityStore identityStore) throws Exception {
        String url = getServerUrl("identity/sfu_cred");

        // Phase 1: send identity
        final JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        final JSONObject p1Result = new JSONObject(postJson(url, request));
        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        final JSONObject p2Result = new JSONObject(postJson(url, request));
        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new ThreemaException(p2Result.getString(JSON_KEY_ERROR));
        }

        String baseUrl = p2Result.getString("sfuBaseUrl");
        if (baseUrl.isEmpty()) {
            throw new ThreemaException("Received empty sfu base url");
        }

        Set<String> allowedSfuHostnameSuffixes = new HashSet<>();

        JSONArray suffixes = p2Result.getJSONArray("allowedSfuHostnameSuffixes");
        for (int i = 0; i < suffixes.length(); i++) {
            allowedSfuHostnameSuffixes.add(suffixes.getString(i));
        }

        String token = p2Result.getString("sfuToken");
        if (token.isEmpty()) {
            throw new ThreemaException("Received empty sfu token");
        }

        int expiration = p2Result.getInt("expiration");
        if (expiration < 1) {
            throw new ThreemaException("Received invalid expiration");
        }
        Instant expirationDate = Instant.now().plus(expiration, ChronoUnit.SECONDS);

        return new SfuToken(baseUrl, allowedSfuHostnameSuffixes, token, expirationDate);
    }

    /**
     * Set the group chat flag for the identity in the given store.
     *
     * @param featureMask   feature mask of the current identity
     * @param identityStore identity store for authentication of request
     * @throws LinkMobileNoException if the server reports an error (should be displayed to the user
     *                               verbatim)
     * @throws Exception             if a network error occurs
     */
    public void setFeatureMask(long featureMask, IdentityStore identityStore) throws Exception {
        String url = getServerUrl("identity/set_featuremask");

        // Phase 1: send identity
        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("featureMask", featureMask);

        logger.debug("Set feature mask phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Set feature mask phase 1: response from server: {}", p1Result);

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("Set feature mask phase 2: sending to server: {}", request);
        JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Set feature mask  phase 2: response from server: {}", p2Result);

        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new ThreemaException(p2Result.getString(JSON_KEY_ERROR));
        }
    }

    /**
     * Fetch the feature masks of the supplied identities
     *
     * @param identities list of IDs to be checked
     * @return list of feature masks (null if a invalid identity was set)
     * @throws Exception on network error
     */
    public Long[] checkFeatureMask(String[] identities) throws Exception {
        String url = getServerUrl("identity/check_featuremask");

        JSONObject request = new JSONObject();

        JSONArray jsonIdentities = new JSONArray();
        for (String identity : identities)
            jsonIdentities.put(identity);
        request.put("identities", jsonIdentities);

        JSONObject result = new JSONObject(this.postJson(url, request));

        JSONArray jsonArrayFeatureMasks = result.getJSONArray("featureMasks");

        Long[] featureMasks = new Long[jsonArrayFeatureMasks.length()];

        for (int i = 0; i < jsonArrayFeatureMasks.length(); i++) {
            if (jsonArrayFeatureMasks.isNull(i)) {
                featureMasks[i] = null;
            } else {
                featureMasks[i] = jsonArrayFeatureMasks.getLong(i);
            }
        }

        return featureMasks;
    }

    /**
     * Check the revocation key
     */
    public CheckRevocationKeyResult checkRevocationKey(IdentityStore identityStore) throws Exception {
        String url = getServerUrl("identity/check_revocation_key");

        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        logger.debug("checkRevocationKey phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("checkRevocationKey phase 1: response from server: {}", p1Result);

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("checkRevocationKey phase 2: sending to server: {}", request);
        JSONObject result = new JSONObject(this.postJson(url, request));
        logger.debug("checkRevocationKey phase 2: response from server: {}", result);

        boolean set = result.getBoolean("revocationKeySet");
        Instant lastChanged = null;

        if (set) {
            SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ");
            lastChanged = dateFormat.parse(result.getString("lastChanged")).toInstant();
        }
        return new CheckRevocationKeyResult(set, lastChanged);
    }

    /**
     * Set the revocation key for the stored identity
     */
    public SetRevocationKeyResult setRevocationKey(
        @NonNull IdentityStore identityStore,
        @NonNull String revocationKey
    ) throws Exception {

        // Calculate key
        byte[] sha256 = sha256(revocationKey);

        String base64KeyPart = Base64.encode(Arrays.copyOfRange(sha256, 0, 4));
        String url = getServerUrl("identity/set_revocation_key");

        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("revocationKey", base64KeyPart);

        // Phase 1: Send identity and revocation key
        logger.debug("setRevocationKey phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("setRevocationKey phase 1: response from server: {}", p1Result);

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("setRevocationKey phase 2: sending to server: {}", request);
        JSONObject result = new JSONObject(this.postJson(url, request));
        logger.debug("setRevocationKey phase 2: response from server: {}", result);

        if (result.getBoolean(JSON_KEY_SUCCESS)) {
            return new SetRevocationKeyResult(true, null);
        } else {
            return new SetRevocationKeyResult(true, result.getString(JSON_KEY_ERROR));
        }
    }

    /**
     * This call is used to check a list of IDs and determine the status of each ID. The response
     * contains a list of status codes, one for each ID in the same order as in the request.
     */
    public CheckIdentityStatesResult checkIdentityStates(String[] identities) throws Exception {
        String url = getServerUrl("identity/check");

        JSONObject request = new JSONObject();

        JSONArray jsonIdentities = new JSONArray();
        for (String identity : identities) {
            jsonIdentities.put(identity);
        }
        request.put("identities", jsonIdentities);

        JSONObject result = new JSONObject(this.postJson(url, request));

        int interval = result.getInt("checkInterval");
        JSONArray jsonStates = result.getJSONArray("states");

        int[] states = new int[jsonStates.length()];

        for (int i = 0; i < jsonStates.length(); i++) {
            states[i] = jsonStates.getInt(i);
        }
        JSONArray jsonTypes = result.getJSONArray("types");
        int[] types = new int[jsonTypes.length()];

        for (int i = 0; i < jsonTypes.length(); i++) {
            types[i] = jsonTypes.getInt(i);
        }

        JSONArray jsonFeatureMasks = result.getJSONArray("featureMasks");
        Long[] featureMasks = new Long[jsonFeatureMasks.length()];

        for (int i = 0; i < jsonFeatureMasks.length(); i++) {
            if (jsonFeatureMasks.isNull(i)) {
                featureMasks[i] = null;
            } else {
                featureMasks[i] = jsonFeatureMasks.getLong(i);
            }
        }

        return new CheckIdentityStatesResult(states,
            types,
            identities,
            interval,
            featureMasks);
    }

    /**
     * Obtain temporary TURN server URLs and credentials, e.g. for use with VoIP.
     *
     * @param identityStore The identity store to use for authentication
     * @param type          The desired TURN server type (usually "voip").
     * @return TURN server info
     * @throws Exception If servers could not be obtained
     */
    public TurnServerInfo obtainTurnServers(IdentityStore identityStore, String type) throws Exception {
        if (identityStore == null || identityStore.getIdentityString() == null || identityStore.getIdentityString().isEmpty()) {
            return null;
        }

        String url = getServerUrl("identity/turn_cred");

        // Phase 1: send identity and type
        JSONObject request = new JSONObject();
        request.put("identity", identityStore.getIdentityString());
        request.put("type", type);

        logger.debug("Obtain TURN servers phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Obtain TURN servers phase 1: response from server: {}", p1Result);

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("Obtain TURN servers phase 2: sending to server: {}", request);
        JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Obtain TURN servers phase 2: response from server: {}", p2Result);

        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new ThreemaException(p2Result.getString(JSON_KEY_ERROR));
        }

        String[] turnUrls = jsonArrayToStringArray(p2Result.getJSONArray("turnUrls"));
        String[] turnUrlsDualStack = jsonArrayToStringArray(p2Result.getJSONArray(
            "turnUrlsDualStack"));
        String turnUsername = p2Result.getString("turnUsername");
        String turnPassword = p2Result.getString("turnPassword");
        int expiration = p2Result.getInt("expiration");
        Instant expirationDate = Instant.now().plus(expiration, ChronoUnit.SECONDS);

        return new TurnServerInfo(turnUrls, turnUrlsDualStack, turnUsername, turnPassword,
            expirationDate);
    }

    @NonNull
    private String[] jsonArrayToStringArray(@NonNull JSONArray jsonArray) throws JSONException {
        String[] stringArray = new String[jsonArray.length()];
        for (int i = 0; i < jsonArray.length(); i++) {
            stringArray[i] = jsonArray.getString(i);
        }
        return stringArray;
    }

    /**
     * Check a license key for direct distribution.
     * <p>
     * This will implicitly check for updates as well.
     *
     * @param licenseKey the license key (format: XXXXX-XXXXX where X = A-Z/0-9)
     * @param deviceId   unique device ID
     * @return result of license check (success status, error message if success = false)
     * @throws Exception on network error
     */
    @WorkerThread
    public CheckLicenseResult checkLicense(
        String licenseKey,
        String deviceId
    ) throws Exception {
        JSONObject request = new JSONObject();
        request.put("licenseKey", licenseKey);
        return this.checkLicense(request, deviceId);
    }

    /**
     * Check a username/password for direct distribution (work only).
     *
     * @param username the license username
     * @param password the license password
     * @param deviceId unique device ID
     * @return result of license check (success status, error message if success = false)
     * @throws Exception on network error
     */
    public CheckLicenseResult checkLicense(String username, String password, String deviceId) throws Exception {
        JSONObject request = new JSONObject();
        request.put("licenseUsername", username);
        request.put("licensePassword", password);
        return this.checkLicense(request, deviceId);
    }

    /**
     * Check license for direct distribution
     *
     * @param request  prefilled json request object
     * @param deviceId unique device ID
     * @return result of license check (success status, error message if success = false)
     * @throws Exception on network error
     */
    private CheckLicenseResult checkLicense(JSONObject request, String deviceId) throws Exception {
        String url = getServerUrl("check_license");
        request.put("deviceId", deviceId);
        request.put("version", version.getFullVersionString());
        request.put("arch", version.getArchitecture());

        JSONObject result = new JSONObject(this.postJson(url, request));

        CheckLicenseResult checkLicenseResult = new CheckLicenseResult();
        if (result.getBoolean(JSON_KEY_SUCCESS)) {
            checkLicenseResult.success = true;

            if (result.has("updateMessage")) {
                checkLicenseResult.updateMessage = result.getString("updateMessage");
            }

            if (result.has("updateUrl")) {
                checkLicenseResult.updateUrl = result.getString("updateUrl");
            }

        } else {
            checkLicenseResult.success = false;
            checkLicenseResult.error = result.getString(JSON_KEY_ERROR);
        }
        return checkLicenseResult;
    }

    /**
     * Fetch all custom work data from work API.
     */
    @NonNull
    public WorkData fetchWorkData(String username, String password, @NonNull String[] identities) throws Exception {
        JSONObject request = new JSONObject();
        request.put("username", username);
        request.put("password", password);

        JSONArray identityArray = new JSONArray();
        for (String identity : identities) {
            identityArray.put(identity);
        }
        request.put("contacts", identityArray);

        HttpRequesterResult httpRequesterResult = httpRequester.post(getWorkServerUrlLegacy() + "fetch2", request);
        if (httpRequesterResult instanceof HttpRequesterResult.Error) {
            var responseCode = ((HttpRequesterResult.Error) httpRequesterResult).responseCode;
            return WorkData.error(responseCode);
        }

        @NonNull String responseBody = ((HttpRequesterResult.Success) httpRequesterResult).responseBody;
        JSONObject jsonResponse = new JSONObject(responseBody);

        String supportUrl = null;
        if (jsonResponse.has("support") && !jsonResponse.isNull("support")) {
            supportUrl = jsonResponse.getString("support");
        }

        String logoDark = null;
        String logoLight = null;
        if (jsonResponse.has("logo")) {
            final JSONObject logos = jsonResponse.getJSONObject("logo");
            if (logos.has("dark") && !logos.isNull("dark")) {
                logoDark = logos.getString("dark");
            }
            if (logos.has("light") && !logos.isNull("light")) {
                logoLight = logos.getString("light");
            }
        }

        int checkInterval = (jsonResponse.has("checkInterval") ?
            jsonResponse.getInt("checkInterval") : 0);

        // Current UNIX-ish timestamp in milliseconds of the server.
        final @Nullable Long timeRaw = jsonResponse.has(JSON_KEY_TIME) ? jsonResponse.getLong(JSON_KEY_TIME) : null;
        final @Nullable Instant time = timeRaw != null ? Instant.ofEpochMilli(timeRaw) : null;
        List<WorkContact> workContacts = new ArrayList<>();
        if (jsonResponse.has("contacts")) {
            JSONArray contacts = jsonResponse.getJSONArray("contacts");

            for (int n = 0; n < contacts.length(); n++) {
                JSONObject contact = contacts.getJSONObject(n);

                // validate fields
                if (contact.has("id") && contact.has("pk")) {
                    workContacts.add(
                        new WorkContact(
                            contact.getString("id"),
                            Base64.decode(contact.getString("pk")),
                            contact.has("first") ? contact.getString("first") : null,
                            contact.has("last") ? contact.getString("last") : null,
                            contact.has(JSON_KEY_JOB_TITLE) ? contact.getString(JSON_KEY_JOB_TITLE) : null,
                            contact.has(JSON_KEY_DEPARTMENT) ? contact.getString(JSON_KEY_DEPARTMENT) : null,
                            contact.has(JSON_KEY_AVAILABILITY) ? contact.getString(JSON_KEY_AVAILABILITY) : null,
                            time
                        )
                    );
                }
            }
        }

        WorkMDMSettings mdm = null;
        if (jsonResponse.has("mdm")) {
            JSONObject jsonMDM = jsonResponse.getJSONObject("mdm");
            var override = jsonMDM.optBoolean("override", false);
            var mdmParameters = new HashMap<String, Object>();
            if (jsonMDM.has("params")) {
                JSONObject jsonMAMParameters = jsonMDM.getJSONObject("params");
                Iterator<String> keys = jsonMAMParameters.keys();
                while (keys.hasNext()) {
                    String currentKey = keys.next();
                    mdmParameters.put(
                        currentKey,
                        jsonMAMParameters.get(currentKey)
                    );
                }
            }
            mdm = new WorkMDMSettings(override, mdmParameters);
        }

        // Since Release: work-directory
        JSONObject jsonResponseOrganization = jsonResponse.optJSONObject("org");
        WorkOrganization organization = null;
        if (jsonResponseOrganization != null) {
            organization = new WorkOrganization(
                jsonResponseOrganization.isNull("name")
                    ? null
                    : jsonResponseOrganization.optString("name")
            );
        }

        WorkDirectorySettings workDirectorySettings = null;
        JSONObject directoryJson = jsonResponse.optJSONObject("directory");
        if (directoryJson != null) {
            var directoryEnabled = directoryJson.optBoolean("enabled", false);
            var directoryCategories = new ArrayList<WorkDirectoryCategory>();
            JSONObject categoriesJson = directoryJson.optJSONObject("cat");
            if (categoriesJson != null) {
                Iterator<String> keys = categoriesJson.keys();
                while (keys.hasNext()) {
                    String categoryId = keys.next();
                    directoryCategories.add(new WorkDirectoryCategory(
                        categoryId,
                        categoriesJson.getString(categoryId)
                    ));
                }
            }
            workDirectorySettings = new WorkDirectorySettings(directoryEnabled, directoryCategories);
        }

        return new WorkData(
            workContacts,
            mdm != null ? mdm : new WorkMDMSettings(),
            workDirectorySettings != null ? workDirectorySettings : new WorkDirectorySettings(),
            organization != null ? organization : new WorkOrganization(),
            logoDark,
            logoLight,
            supportUrl,
            checkInterval,
            0
        );
    }


    /**
     * Fetch work contacts from work api
     *
     * @param username   Threema Work license username
     * @param password   Threema Work license password
     * @param identities List of Threema IDs to check
     * @return List of valid threema work contacts - empty list if there are no matching contacts in
     * this package.
     */
    @NonNull
    public List<WorkContact> fetchWorkContacts(
        @NonNull String username,
        @NonNull String password,
        @NonNull String[] identities
    ) throws Exception {

        List<WorkContact> contactsList = new ArrayList<>();
        JSONObject request = new JSONObject();
        request.put("username", username);
        request.put("password", password);

        JSONArray identityArray = new JSONArray();
        for (String identity : identities) {
            identityArray.put(identity);
        }
        request.put("contacts", identityArray);

        final @NonNull String data = this.postJson(getWorkServerUrlLegacy() + "identities", request);
        if (data.isEmpty()) {
            return contactsList;
        }

        JSONObject jsonResponse = new JSONObject(data);

        // Current UNIX-ish timestamp in milliseconds of the server.
        final @Nullable Long timeRaw = jsonResponse.has(JSON_KEY_TIME) ? jsonResponse.getLong(JSON_KEY_TIME) : null;
        final @Nullable Instant time = timeRaw != null ? Instant.ofEpochMilli(timeRaw) : null;

        if (jsonResponse.has("contacts")) {
            JSONArray contacts = jsonResponse.getJSONArray("contacts");

            for (int n = 0; n < contacts.length(); n++) {
                JSONObject contact = contacts.getJSONObject(n);

                //validate fields
                if (contact.has("id") && contact.has("pk")) {
                    contactsList.add(
                        new WorkContact(
                            contact.getString("id"),
                            Base64.decode(contact.getString("pk")),
                            contact.isNull("first") ? null : contact.getString("first"),
                            contact.isNull("last") ? null : contact.getString("last"),
                            contact.isNull(JSON_KEY_JOB_TITLE) ? null : contact.getString(JSON_KEY_JOB_TITLE),
                            contact.isNull(JSON_KEY_DEPARTMENT) ? null : contact.getString(JSON_KEY_DEPARTMENT),
                            contact.isNull(JSON_KEY_AVAILABILITY) ? null : contact.getString(JSON_KEY_AVAILABILITY),
                            time
                        )
                    );
                }
            }
        }

        return contactsList;
    }

    /**
     * Search the threema work directory without categories.
     */
    public WorkDirectory fetchWorkDirectory(
        @NonNull String username,
        @NonNull String password,
        @NonNull IdentityStore identityStore,
        @NonNull WorkDirectoryFilter filter
    ) throws Exception {
        JSONObject request = new JSONObject();
        request.put("username", username);
        request.put("password", password);
        request.put("identity", identityStore.getIdentityString());
        request.put("query", filter.getQuery());

        // Filter category
        if (filter.getCategories() != null && !filter.getCategories().isEmpty()) {
            JSONArray jsonCategories = new JSONArray();
            for (WorkDirectoryCategory category : filter.getCategories()) {
                jsonCategories.put(category.id);
            }
            request.put("categories", jsonCategories);
        }

        // Sorting
        JSONObject jsonSort = new JSONObject();

        jsonSort.put("asc", filter.isSortAscending());
        //noinspection SwitchStatementWithTooFewBranches
        switch (filter.getSortBy()) {
            case WorkDirectoryFilter.SORT_BY_LAST_NAME:
                jsonSort.put("by", "lastName");
                break;
            default:
                jsonSort.put("by", "firstName");
                break;
        }

        request.put("sort", jsonSort);

        // Paging
        request.put("page", filter.getPage());

        final @NonNull String data = this.postJson(getWorkServerUrlLegacy() + "directory", request);
        // Verify request
        if (data.isEmpty()) {
            return null;
        }

        JSONObject jsonResponse = new JSONObject(data);

        if (jsonResponse.has("contacts") && !jsonResponse.isNull("contacts")) {

            // Verify content
            JSONArray contacts = jsonResponse.getJSONArray("contacts");

            int total = contacts.length();
            int pageSize = total;
            WorkDirectoryFilter filterNext = null;
            WorkDirectoryFilter filterPrevious = null;

            if (jsonResponse.has("paging") && !jsonResponse.isNull("paging")) {
                JSONObject paging = jsonResponse.getJSONObject("paging");

                pageSize = paging.optInt("size", pageSize);
                total = paging.optInt("total", total);
                if (paging.has("next")) {
                    // Next filter
                    filterNext = filter.copy()
                        .page(jsonResponse.optInt("next", filter.getPage() + 1));
                }
                if (paging.has("prev")) {
                    // Next filter
                    filterPrevious = filter.copy()
                        .page(jsonResponse.optInt("prev", filter.getPage() - 1));
                }
            }

            WorkDirectory workDirectory = new WorkDirectory(
                total,
                pageSize,
                filter,
                filterNext,
                filterPrevious
            );

            // Current UNIX-ish timestamp in milliseconds of the server.
            final @Nullable Long workLastFullSyncAtRaw = jsonResponse.has(JSON_KEY_TIME) ? jsonResponse.getLong(JSON_KEY_TIME) : null;
            final @Nullable Instant workLastFullSyncAt = workLastFullSyncAtRaw != null ? Instant.ofEpochMilli(workLastFullSyncAtRaw) : null;

            for (int n = 0; n < contacts.length(); n++) {
                JSONObject contact = contacts.getJSONObject(n);

                //validate fields
                if (contact.has("id") && contact.has("pk")) {
                    WorkDirectoryContact directoryContact = new WorkDirectoryContact(
                        contact.getString("id"),
                        Base64.decode(contact.getString("pk")),
                        contact.has("first")
                            ? (contact.isNull("first") ? null : contact.optString("first"))
                            : null,
                        contact.has("last")
                            ? (contact.isNull("last") ? null : contact.optString("last"))
                            : null,
                        contact.has(JSON_KEY_JOB_TITLE)
                            ? (contact.isNull(JSON_KEY_JOB_TITLE) ? null : contact.optString(JSON_KEY_JOB_TITLE))
                            : null,
                        contact.has(JSON_KEY_DEPARTMENT)
                            ? (contact.isNull(JSON_KEY_DEPARTMENT) ? null : contact.optString(JSON_KEY_DEPARTMENT))
                            : null,
                        contact.isNull(JSON_KEY_AVAILABILITY)
                            ? null
                            : contact.getString(JSON_KEY_AVAILABILITY),
                        workLastFullSyncAt,
                        contact.has("csi")
                            ? (contact.isNull("csi") ? null : contact.optString("csi"))
                            : null
                    );

                    if (!contact.isNull("org")) {
                        JSONObject jsonResponseOrganization = contact.optJSONObject("org");

                        if (jsonResponseOrganization != null && !jsonResponseOrganization.isNull("name")) {
                            directoryContact.organization.setName(
                                jsonResponseOrganization.optString("name")
                            );
                        }
                    }

                    JSONArray categoryArray = contact.optJSONArray("cat");
                    if (categoryArray != null) {
                        for (int cN = 0; cN < categoryArray.length(); cN++) {
                            directoryContact.categoryIds.add(categoryArray.getString(cN));
                        }
                    }

                    workDirectory.workContacts.add(directoryContact);
                }
            }

            return workDirectory;
        }

        // Invalid request
        return null;

    }

    /**
     * Update work info of a license
     *
     * @param username      the license username
     * @param password      the license password
     * @param identityStore store of the work identity
     * @param firstName     from MDM property th_firstname
     * @param lastName      from MDM property th_lastname
     * @param jobTitle      from MDM property th_job_title
     * @param department    from MDM property th_department
     * @param csi           from MDM property th_csi
     * @param category      from MDM property th_category
     * @return result of license check (success status, error message if success = false)
     * @throws Exception on network error
     */
    public boolean updateWorkInfo(
        String username,
        String password,
        IdentityStore identityStore,
        @Nullable String firstName,
        @Nullable String lastName,
        @Nullable String jobTitle,
        @Nullable String department,
        @Nullable String csi,
        @Nullable String category,
        @Nullable String mdmSource
    ) throws Exception {
        String url = getServerUrl("identity/update_work_info");
        JSONObject request = new JSONObject();
        request.put("licenseUsername", username);
        request.put("licensePassword", password);
        request.put("identity", identityStore.getIdentityString());
        request.put("publicNickname", identityStore.getPublicNickname());
        request.put("version", getUpdateWorkInfoVersion(mdmSource));
        if (firstName != null) {
            request.put("firstName", firstName);
        }
        if (lastName != null) {
            request.put("lastName", lastName);
        }
        if (csi != null) {
            request.put("csi", csi);
        }
        if (category != null) {
            request.put("category", category);
        }

        request.put(JSON_KEY_JOB_TITLE, jobTitle != null ? jobTitle : NULL);
        request.put(JSON_KEY_DEPARTMENT, department != null ? department : NULL);

        logger.debug("Update work info phase 1: sending to server: {}", request);
        JSONObject p1Result = new JSONObject(this.postJson(url, request));
        logger.debug("Update work info phase 1: response from server: {}", p1Result);

        makeTokenResponse(p1Result, request, identityStore);

        // Phase 2: send token response
        logger.debug("Update work info phase 2: sending to server: {}", request);
        JSONObject p2Result = new JSONObject(this.postJson(url, request));
        logger.debug("Update work info phase 2: response from server: {}", p2Result);

        if (!p2Result.getBoolean(JSON_KEY_SUCCESS)) {
            throw new UpdateWorkInfoException(p2Result.getString(JSON_KEY_ERROR));
        }

        return true;
    }

    /**
     * Get the full app version.
     * <p>
     * If provided also append the mdm source to the version. This might seem to not be the
     * appropriate location for this information but has been specified in ANDR-2213 and "Update
     * Work Info" in documentation.
     *
     * @param mdmSource The source(s) of the active mdm parameters
     * @return The version string
     */
    @NonNull
    private String getUpdateWorkInfoVersion(@Nullable String mdmSource) {
        StringBuilder updateWorkInfoVersion = new StringBuilder(version.getFullVersionString());
        if (mdmSource != null) {
            updateWorkInfoVersion.append(";");
            updateWorkInfoVersion.append(mdmSource);
        }
        return updateWorkInfoVersion.toString();
    }

    @NonNull
    private String doGet(@NonNull String urlString) throws IOException {
        HttpRequesterResult httpRequesterResult = httpRequester.get(urlString);
        if (httpRequesterResult instanceof HttpRequesterResult.Error) {
            throw new IOException("HTTP GET failed. Server response code: " + ((HttpRequesterResult.Error) httpRequesterResult).responseCode);
        }
        return ((HttpRequesterResult.Success) httpRequesterResult).responseBody;
    }

    /**
     * Send a HTTP POST request with the specified body to the specified URL.
     * <p>
     * The `Content-Type` header will be set to `application/json`, and the `User-Agent` will be set
     * appropriately as well.
     *
     * @param urlStr The target URL
     * @param body   The request body
     * @return The response body, UTF-8 decoded
     * @throws HttpPostFailedException If the response code is not in 200..299
     * @throws IOException In case of a network error or if the response body could not be read in full
     */
    @NonNull
    protected String postJson(@NonNull String urlStr, @NonNull JSONObject body) throws IOException {
        HttpRequesterResult httpRequesterResult = httpRequester.post(urlStr, body);
        if (httpRequesterResult instanceof HttpRequesterResult.Error) {
            HttpRequesterResult.Error httpRequesterResultError = (HttpRequesterResult.Error) httpRequesterResult;
            throw new HttpPostFailedException(httpRequesterResultError.responseCode, httpRequesterResultError.responseBody);
        }
        return ((HttpRequesterResult.Success) httpRequesterResult).responseBody;
    }

    /**
     * Create a token response for a two-phase API request by updating the original request JSON
     * object.
     *
     * @param p1Result      Phase 1 response.
     * @param requestBody   Phase 1 request body. This request body will be updated with the signed token.
     * @param identityStore Identity store used to sign the token.
     * @throws JSONException    if a required field cannot be retrieved from the `p1Result`
     * @throws ThreemaException if the token is invalid or if signing fails
     */
    private void makeTokenResponse(
        @NonNull JSONObject p1Result,
        @NonNull JSONObject requestBody,
        @NonNull IdentityStore identityStore
    ) throws JSONException, ThreemaException {
        try {
            byte[] token = Base64.decode(p1Result.getString("token"));
            byte[] tokenRespKeyPub = Base64.decode(p1Result.getString("tokenRespKeyPub"));

            // Create authenticator response for token with our secret key
            byte[] sharedSecret = identityStore.calcSharedSecret(tokenRespKeyPub);
            if (sharedSecret == null) {
                throw new ThreemaException("Could not calculate shared secret");
            }
            byte[] response;
            try {
                response = challengeResponseHelper.calculateResponse(sharedSecret, token);
            } catch (IllegalArgumentException e) {
                throw new ThreemaException("Failed to calculate challenge response for token", e);
            }

            requestBody.put("token", Base64.encode(token));
            requestBody.put("response", Base64.encode(response));
        } catch (IllegalArgumentException e) {
            throw new ThreemaException("Invalid Base64", e);
        }
    }

    private String getServerUrl(@NonNull String path) throws ThreemaException {
        return serverAddressProvider.getDirectoryServerUrl(path);
    }

    private String getWorkServerUrlLegacy() throws ThreemaException {
        return serverAddressProvider.getWorkServerUrlLegacy();
    }

    public static class FetchIdentityResult {
        public String identity;
        public byte[] publicKey;
        /**
         * @deprecated use {@link #featureMask} instead.
         */
        @Deprecated
        public int featureLevel;
        public long featureMask;
        public int state;
        public int type;
    }

    public static class FetchIdentityPrivateResult {
        public String serverGroup;
        public String email;
        public String mobileNo;
    }

    public static class MatchIdentityResult {
        @NonNull
        public byte[] publicKey;
        @Nullable
        public String phoneNumber;
        @Nullable
        public String emailAddress;

        public MatchIdentityResult(@NonNull byte[] publicKey) {
            this.publicKey = publicKey;
        }
    }

    public static class CheckLicenseResult {
        public boolean success;
        public String error;
        public String updateMessage;
        public String updateUrl;
    }

    public static class CheckIdentityStatesResult {
        public final int[] states;
        public final int[] types;
        public final String[] identities;
        public final int checkInterval;
        public final Long[] featureMasks;

        public CheckIdentityStatesResult(int[] states,
                                         int[] types,
                                         String[] identities,
                                         int checkInterval,
                                         Long[] featureMasks) {
            this.states = states;
            this.identities = identities;
            this.types = types;
            this.checkInterval = checkInterval;
            this.featureMasks = featureMasks;
        }
    }

    public static class CheckRevocationKeyResult {
        public final boolean isSet;
        public final Instant lastChanged;

        public CheckRevocationKeyResult(boolean isSet, Instant lastChanged) {
            this.isSet = isSet;
            this.lastChanged = lastChanged;
        }
    }

    public static class SetRevocationKeyResult {
        public final boolean success;
        public final String error;

        public SetRevocationKeyResult(boolean success, String error) {
            this.success = success;
            this.error = error;
        }
    }

    public static class TurnServerInfo {
        public final String[] turnUrls;
        public final String[] turnUrlsDualStack;
        public final String turnUsername;
        public final String turnPassword;
        public final Instant expirationDate;

        public TurnServerInfo(String[] turnUrls, String[] turnUrlsDualStack, String turnUsername,
                              String turnPassword, Instant expirationDate) {
            this.turnUrls = turnUrls;
            this.turnUrlsDualStack = turnUrlsDualStack;
            this.turnUsername = turnUsername;
            this.turnPassword = turnPassword;
            this.expirationDate = expirationDate;
        }
    }
}
