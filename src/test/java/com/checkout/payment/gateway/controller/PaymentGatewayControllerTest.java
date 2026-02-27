package com.checkout.payment.gateway.controller;


import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@SpringBootTest
@AutoConfigureMockMvc
// NOTE: these tests call the real bank simulator at localhost:8080.  Make sure
// `docker-compose up` (or some other mechanism) has started mountebank before
// executing the suite; otherwise HTTP calls will fail.
class PaymentGatewayControllerTest {

  @Autowired
  private MockMvc mvc;
  @Autowired
  PaymentsRepository paymentsRepository;

  @Test
  void whenPaymentWithIdExistThenCorrectPaymentIsReturned() throws Exception {
    PostPaymentResponse payment = new PostPaymentResponse();
    payment.setId(UUID.randomUUID());
    payment.setAmount(10);
    payment.setCurrency("USD");
    payment.setStatus(PaymentStatus.AUTHORIZED);
    payment.setExpiryMonth(12);
    payment.setExpiryYear(2027);
    payment.setCardNumberLastFour(4321);

    paymentsRepository.add(payment);

    mvc.perform(MockMvcRequestBuilders.get("/payment/" + payment.getId()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value(payment.getStatus().getName()))
        .andExpect(jsonPath("$.cardNumberLastFour").value(payment.getCardNumberLastFour()))
        .andExpect(jsonPath("$.expiryMonth").value(payment.getExpiryMonth()))
        .andExpect(jsonPath("$.expiryYear").value(payment.getExpiryYear()))
        .andExpect(jsonPath("$.currency").value(payment.getCurrency()))
        .andExpect(jsonPath("$.amount").value(payment.getAmount()));
  }

  @Test
  void whenPaymentWithIdDoesNotExistThen404IsReturned() throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/payment/" + UUID.randomUUID()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Page not found"));
  }

  @Test
  void whenValidPaymentWithEvenCardNumberThenDeclinedBySimulator() throws Exception {
    // Card ending in 2 (even) is declined by simulator (rule: 1,3,5,7,9 authorized)
    String json = "{" +
        "\"cardNumber\":\"4111111111111112\"," +
        "\"expiry_month\":12," +
        "\"expiry_year\":2027," +
        "\"currency\":\"USD\"," +
        "\"amount\":100," +
        "\"cvv\":\"123\"}";

    mvc.perform(MockMvcRequestBuilders.post("/payment")
        .contentType(MediaType.APPLICATION_JSON)
        .content(json))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").exists())
        .andExpect(jsonPath("$.status").value("Declined"))
        .andExpect(jsonPath("$.cardNumberLastFour").value(1112));
  }

  @Test
  void whenValidPaymentWithOddCardNumberThenAuthorizedBySimulator() throws Exception {
    // Card ending in 1 (odd) is authorized by simulator (rule: 1,3,5,7,9 authorized)
    String json = "{" +
        "\"cardNumber\":\"4111111111111111\"," +
        "\"expiry_month\":12," +
        "\"expiry_year\":2027," +
        "\"currency\":\"USD\"," +
        "\"amount\":100," +
        "\"cvv\":\"123\"}";

    String response = mvc.perform(MockMvcRequestBuilders.post("/payment")
        .contentType(MediaType.APPLICATION_JSON)
        .content(json))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").exists())
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.cardNumberLastFour").value(1111))
        .andReturn()
        .getResponse()
        .getContentAsString();

    // verify we can retrieve it
    String id = JsonPath.read(response, "$.id");
    mvc.perform(MockMvcRequestBuilders.get("/payment/" + id))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id))
        .andExpect(jsonPath("$.status").value("Authorized"));
  }

  @Test
  void whenInvalidPaymentRequestThen400IsReturned() throws Exception {
    // validation happens before HTTP call to simulator
    String bad = "{" +
        "\"cardNumber\":\"123\"," +
        "\"expiry_month\":13," +
        "\"expiry_year\":2020," +
        "\"currency\":\"XXX\"," +
        "\"amount\":-1," +
        "\"cvv\":\"12a\"}";

    mvc.perform(MockMvcRequestBuilders.post("/payment")
        .contentType(MediaType.APPLICATION_JSON)
        .content(bad))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Rejected - card number must be 14-19 digits"));
  }


  @Test
  void whenMissingRequiredFieldsThenSimulatorReturns400() throws Exception {
    // Send request missing required fields to simulator
    String json = "{" +
        "\"cardNumber\":\"4111111111111111\"," +
        "\"expiry_month\":12," +
        "\"expiry_year\":2027" +
        // missing currency, amount, cvv
        "}";

    mvc.perform(MockMvcRequestBuilders.post("/payment")
        .contentType(MediaType.APPLICATION_JSON)
        .content(json))
        .andExpect(status().isBadRequest());
  }
}
