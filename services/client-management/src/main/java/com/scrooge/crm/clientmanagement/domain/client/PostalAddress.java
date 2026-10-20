package com.scrooge.crm.clientmanagement.domain.client;

public record PostalAddress(String address, String city, String state, String country, String postalCode) {

    public PostalAddress {
        address = NormalizedText.required(address, "address", 5, 100);
        city = NormalizedText.required(city, "city", 2, 50);
        state = NormalizedText.required(state, "state", 2, 50);
        country = NormalizedText.required(country, "country", 2, 50);
        postalCode = NormalizedText.required(postalCode, "postalCode", 4, 10);
    }
}

