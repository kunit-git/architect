package dev.architect.profiles;

/**
 * What one bundled language contributes to an installation: its capabilities and the services
 * behind them (checks, derivations, edit policies, text notations, layouts), its bundled packages
 * with their released versions, form presentations and record migrations. The composition root
 * lists the modules; one {@link #contribute} call installs a language.
 */
@FunctionalInterface
public interface LanguageModule {
  void contribute(Capabilities.Builder builder);
}
