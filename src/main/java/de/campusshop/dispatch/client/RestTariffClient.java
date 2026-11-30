package de.campusshop.dispatch.client;

import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Optional;

/**
 * Calls the external tariff service ({@code GET {url}/tariffs/{tariffCode}}).
 *
 * <p>Base URL and timeouts are already set on the injected {@link RestClient} in
 * {@link de.campusshop.dispatch.config.TariffClientConfig}.
 *
 */
@Component
@ConditionalOnProperty(name = "tariff-service.mode", havingValue = "rest", matchIfMissing = true)
public class RestTariffClient implements TariffClient {

    private static final Logger log = LoggerFactory.getLogger(RestTariffClient.class);

    private final RestClient restClient;
    private final ManifestMapper mapper;

    public RestTariffClient(RestClient tariffRestClient, ManifestMapper mapper) {
        this.restClient = tariffRestClient;
        this.mapper = mapper;
    }

    /**
     * Calls the tariff service and maps the JSON to the internal model. A {@code 404}, a timeout or
     * any other failure must end as an empty result, never as an exception.
     */

    /** needs to receive a tariff code
     *make a HTTP GET request to the external tariff service
     * receive the JSON response
     * convert the JSON into a tariffresponse java object
     * convert that response into interal Tariff object using manifest mapper
     * return tariff inside an optional
     * if anything goes wrong, return optional.empty() rather than throwing an exception.
     */
    @Override
    public Optional<Tariff> findTariff(String tariffCode) {

        try {
            TariffResponse response = restClient.get()
                    .uri("/tariffs/{tariffCode}", tariffCode)
                    .retrieve()
                    .body(TariffResponse.class);
            if (response ==null){
                return Optional.empty();
            }
            Tariff tariff = mapper.toTariff(response);
            return Optional.ofNullable(tariff);

        }catch (Exception exception){
            log.warn(
                    "Could not retrieve tariff for code: {}",
                    tariffCode,
                    exception
            );
            return Optional.empty();
        }
    }
}
