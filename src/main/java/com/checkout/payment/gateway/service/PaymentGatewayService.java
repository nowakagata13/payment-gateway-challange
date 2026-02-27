package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import java.util.UUID;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class PaymentGatewayService {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayService.class);

  private final PaymentsRepository paymentsRepository;
  private final RestTemplate restTemplate;
  private final String bankUrl;

  public PaymentGatewayService(PaymentsRepository paymentsRepository,
      RestTemplate restTemplate,
      @Value("${bank.url:http://localhost:8080}") String bankUrl) {
    this.paymentsRepository = paymentsRepository;
    this.restTemplate = restTemplate;
    this.bankUrl = bankUrl;
  }

  public PostPaymentResponse getPaymentById(UUID id) {
    Objects.requireNonNull(id, "id must not be null");
    LOG.debug("Requesting access to payment with ID {}", id);
    return paymentsRepository.get(id)
        .orElseThrow(() -> new EventProcessingException("Invalid ID"));
  }

  public UUID processPayment(PostPaymentRequest paymentRequest) {
    Objects.requireNonNull(paymentRequest, "paymentRequest must not be null");
    // perform basic validation on the incoming request according to the requirements
    validateRequest(paymentRequest);

    // call the acquiring bank simulator.  The simulator's
    // behaviour is defined in imposters/bank_simulator.ejs 
    PaymentStatus bankStatus = callAcquiringBank(paymentRequest);

    // construct a response object that will be stored and returned to the
    // caller.
    PostPaymentResponse response = new PostPaymentResponse();
    UUID id = UUID.randomUUID();
    response.setId(id);
    response.setStatus(bankStatus);
    response.setCardNumberLastFour(paymentRequest.getCardNumberLastFour());
    response.setExpiryMonth(paymentRequest.getExpiryMonth());
    response.setExpiryYear(paymentRequest.getExpiryYear());
    response.setCurrency(paymentRequest.getCurrency());
    response.setAmount(paymentRequest.getAmount());

    // add the payment data to the storage
    paymentsRepository.add(response);
    LOG.debug("Stored payment {} with status {}", id, bankStatus);

    return id;
  }

  /**
   * Calls the external acquiring‑bank simulator using HTTP.  The mountebank
   * stub listens on `${bank.url}/payments` and its behaviour is described in
   * `imposters/bank_simulator.ejs`.
   * The method converts the payment request into the JSON format expected by
   * the simulator, executes a POST and inspects the response.  
   */
  private PaymentStatus callAcquiringBank(PostPaymentRequest request) {
    String url = bankUrl + "/payments";
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);

    // simulator expects: card_number, expiry_date, currency, amount, cvv
    Map<String, Object> body = Map.of(
        "card_number", request.getCardNumber(),
        "expiry_date", request.getExpiryDate(),
        "currency", request.getCurrency(),
        "amount", request.getAmount(),
        "cvv", request.getCvv()
    );

    HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);
    try {
      ResponseEntity<Map> resp = restTemplate.postForEntity(url, entity, Map.class);
      int code = resp.getStatusCodeValue();
      if (code == 200) {
        Map<String,Object> bodyMap = resp.getBody();
        Object auth = (bodyMap != null) ? bodyMap.get("authorized") : null;
        if (auth instanceof Boolean && (Boolean) auth) {
          return PaymentStatus.AUTHORIZED;
        }
        return PaymentStatus.DECLINED;
      }
      if (code == 400) {
        // treat simulator 400 as a declined/invalid upstream request
        return PaymentStatus.DECLINED;
      }
      // other codes indicate a processing problem upstream
      throw new EventProcessingException("Acquiring bank unavailable");
    } catch (RestClientException e) {
      LOG.error("Error calling bank simulator", e);
      throw new EventProcessingException("Acquiring bank error");
    }
  }

  /**
   * Validates business rules for a payment request.
   * Any violation results in an IllegalArgumentException with a message "Rejected"
   */
  private void validateRequest(PostPaymentRequest req) {
    if (req == null) {
      throw new IllegalArgumentException("Rejected - request body was null");
    }

    // card number rules
    String number = req.getCardNumber();
    if (number == null || !number.matches("\\d{14,19}")) {
      throw new IllegalArgumentException("Rejected - card number must be 14-19 digits");
    }

    // expiry rules: month 1-12 and date in future
    if (req.getExpiryMonth() < 1 || req.getExpiryMonth() > 12) {
      throw new IllegalArgumentException("Rejected - expiry month must be between 1 and 12");
    }
    java.time.YearMonth today = java.time.YearMonth.now();
    java.time.YearMonth expiry = java.time.YearMonth.of(req.getExpiryYear(), req.getExpiryMonth());
    if (!expiry.isAfter(today)) {
      throw new IllegalArgumentException("Rejected - card has expired");
    }

    // currency validation against a small allowed list
    if (req.getCurrency() == null ||
        !(req.getCurrency().equals("USD") || req.getCurrency().equals("EUR") || req.getCurrency().equals("GBP"))) {
      throw new IllegalArgumentException("Rejected - unsupported currency");
    }
    if (req.getCurrency().length() != 3) {
      throw new IllegalArgumentException("Rejected - currency must be 3 characters");
    }

    // amount must be non-negative integer
    if (req.getAmount() < 0) {
      throw new IllegalArgumentException("Rejected - amount must be zero or positive");
    }

    // cvv validation
    String cvv = req.getCvv();
    if (cvv == null || !cvv.matches("\\d{3,4}")) {
      throw new IllegalArgumentException("Rejected - cvv must be 3 or 4 digits");
    }
  }
}
