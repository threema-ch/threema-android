package ch.threema.app.services;

import android.content.Context;
import android.telephony.TelephonyManager;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber;

import java.util.Locale;


import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class LocaleServiceImpl implements LocaleService {
    private final Context appContext;
    private String countryIsoCode;
    private PhoneNumberUtil phoneNumberUtil;

    public LocaleServiceImpl(Context appContext) {
        this.appContext = appContext;
    }

    public String getCountryIsoCode() {
        if (this.countryIsoCode == null) {
            try {
                TelephonyManager tm = (TelephonyManager) appContext.getSystemService(Context.TELEPHONY_SERVICE);
                this.countryIsoCode = tm.getSimCountryIso().toUpperCase(Locale.US);
            } catch (Exception x) {
                //do nothing
                //is TELEPHONY_SERVICE disabled?
            }

            if (this.countryIsoCode == null || this.countryIsoCode.isEmpty()) {
                this.countryIsoCode = Locale.getDefault().getCountry();
            }
        }

        return this.countryIsoCode;
    }

    public String getNormalizedPhoneNumber(String phoneNumber) {
        Phonenumber.PhoneNumber parsedPhoneNumber = this.getPhoneNumber(phoneNumber);
        if (parsedPhoneNumber != null) {
            return this.getPhoneNumberUtil().format(parsedPhoneNumber, PhoneNumberUtil.PhoneNumberFormat.E164);
        }

        return null;
    }

    @Override
    public String getHRPhoneNumber(String phoneNumber) {
        Phonenumber.PhoneNumber parsedPhoneNumber = this.getPhoneNumber(phoneNumber);
        if (parsedPhoneNumber != null) {
            return this.getPhoneNumberUtil().format(parsedPhoneNumber, PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL);
        }
        // return unformatted number
        return phoneNumber;
    }

    public boolean validatePhoneNumber(String phoneNumber) {
        Phonenumber.PhoneNumber parsedPhoneNumber;
        try {
            parsedPhoneNumber = this.getPhoneNumberUtil().parse(phoneNumber, this.getCountryIsoCode());
        } catch (NumberParseException e) {
            return false;
        }

        return phoneNumberUtil.isValidNumber(parsedPhoneNumber);

    }

    @Override
    public String getCountryCodePhonePrefix() {
        String region = getCountryIsoCode();
        if (!isNullOrEmpty(region)) {
            int countryCode = getPhoneNumberUtil().getCountryCodeForRegion(region);
            if (countryCode > 0) {
                return "+" + countryCode;
            }
        }
        return "";
    }

    private PhoneNumberUtil getPhoneNumberUtil() {
        if (this.phoneNumberUtil == null) {
            this.phoneNumberUtil = PhoneNumberUtil.getInstance();
        }

        return this.phoneNumberUtil;
    }

    private Phonenumber.PhoneNumber getPhoneNumber(String phoneNumber) {
        if (phoneNumber == null) {
            return null;
        }

        Phonenumber.PhoneNumber parsedPhoneNumber;
        try {
            parsedPhoneNumber = this.getPhoneNumberUtil().parse(phoneNumber, this.getCountryIsoCode());
        } catch (NumberParseException | IllegalStateException | NullPointerException e) {
            return null;
        }

        return parsedPhoneNumber;
    }
}
