# frozen_string_literal: true

source 'https://rubygems.org'

gem 'danger-dangermattic', '~> 1.2'
gem 'fastlane', '~> 2'

### Fastlane Plugins

gem 'fastlane-plugin-firebase_app_distribution', '~> 1.0'
gem 'fastlane-plugin-sentry'
# TEMPORARY: point at the release-toolkit branch to validate the new `find_or_create_pull_request`
# action used by the `update_translations` lane. Revert to `~> 14.7` once it ships in a tagged release.
# gem 'fastlane-plugin-wpmreleasetoolkit', '~> 14.7'
gem 'fastlane-plugin-wpmreleasetoolkit', git: 'https://github.com/wordpress-mobile/release-toolkit', branch: 'add/find-or-create-pull-request'
# gem 'fastlane-plugin-wpmreleasetoolkit', path: '../../release-toolkit'

### Gems needed only for generating Promo Screenshots
group :screenshots, optional: true do
  gem 'rmagick', '~> 7.0'
end

# Security: https://github.com/lostisland/faraday/pull/1665
# Faraday 2.0 is not compatible with Fastlane
gem 'faraday', '~> 1.10', '>= 1.10.5'
