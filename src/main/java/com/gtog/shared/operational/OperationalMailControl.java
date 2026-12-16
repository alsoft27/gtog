package com.gtog.shared.operational;

public interface OperationalMailControl {
	boolean runJob(Operation operation, Runnable work);
	boolean beforeReservation(Operation operation);
	boolean allowRecipient(Operation operation);
}
