package com.scrooge.crm.accountmanagement.api;
import static org.junit.jupiter.api.Assertions.*;
import com.scrooge.crm.accountmanagement.api.dto.CreateAccountRequest;
import jakarta.validation.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.*;
class CreateAccountRequestTest {
	static Validator validator;
	@BeforeAll
	static void setup() {
		validator = Validation.buildDefaultValidatorFactory().getValidator();
	}
	CreateAccountRequest request(String amount, String currency) {
		return new CreateAccountRequest(UUID.randomUUID(), "Business", "Pending", LocalDate.now(),
				new BigDecimal(amount), currency, "SG-CBD-01");
	}
	@Test
	void fourFractionalDigitsAreAccepted() {
		assertTrue(validator.validate(request("0.0001", "SGD")).isEmpty());
	}
	@Test
	void fiveFractionalDigitsAreRejectedWithoutRounding() {
		assertFalse(validator.validate(request("1.00001", "SGD")).isEmpty());
	}
	@Test
	void negativeDepositIsRejected() {
		assertFalse(validator.validate(request("-0.0001", "SGD")).isEmpty());
	}
	@Test
	void nonSingaporeCurrencyIsRejected() {
		assertFalse(validator.validate(request("1.00", "USD")).isEmpty());
	}
}
