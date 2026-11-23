package com.scamintervention.archfixture.ok.worker;

/** A worker may call another feature's public service. */
public class Job {
    com.scamintervention.archfixture.ok.features.alpha.AlphaService service;
    com.scamintervention.archfixture.ok.features.transfer.TransferService transfers;
}
