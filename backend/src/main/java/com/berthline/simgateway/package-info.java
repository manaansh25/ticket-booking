/**
 * SIMULATED payment gateway. It stands in for another company's system and is reached only through
 * {@link com.berthline.simgateway.SimGatewayApi} and signed HTTP callbacks; it shares no tables with
 * the payment module. No real money, card or bank detail is ever involved.
 */
package com.berthline.simgateway;
