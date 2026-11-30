package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Prices one parcel: {@code (baseFee + pricePerKg × weightKg) × (1 + fuelSurchargeRate)}, rounded
 * half-up to two decimals.
 *
 *
 */
@Component
public class ChargeCalculator {

    public BigDecimal charge(Tariff tariff, BigDecimal weightKg) {
        //charge = (baseFee + pricePerkg x weightKg) x (1 + fuelSurchargeRate) rounded half-up to two decimals
        BigDecimal weightCost = tariff.pricePerKg().multiply(weightKg);
        BigDecimal addBase = weightCost.add(tariff.baseFee());
        BigDecimal fuel = tariff.fuelSurchargeRate().add(BigDecimal.ONE);
        BigDecimal total = addBase.multiply(fuel);
        return total.setScale(2, RoundingMode.HALF_UP);
    }
}
