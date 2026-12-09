package dev.alertops.notify;

/**
 * Published when deliveries were added; the dispatcher sends them once the transaction
 * that added them has committed.
 */
public record DeliveriesEnqueued(int count) {

}
