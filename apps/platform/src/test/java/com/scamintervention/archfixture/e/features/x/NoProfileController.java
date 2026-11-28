package com.scamintervention.archfixture.e.features.x;

/** Violates 9e: no @Profile, so it would also run in the worker. */
@org.springframework.web.bind.annotation.RestController
public class NoProfileController {
}
