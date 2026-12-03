Pod::Spec.new do |s|
  s.name = 'SecureSharkScreenCapture'
  s.version = '1.0.0'
  s.summary = 'Screen capture state for Secure Shark'
  s.description = 'Reports whether the screen is recorded, mirrored or sent over AirPlay, without any content.'
  s.license = { :type => 'MIT' }
  s.author = 'Secure Shark'
  s.homepage = 'https://github.com/TamNgx179/AI-Assistant-for-Scam-Intervention'
  s.platforms = { :ios => '16.4' }
  s.source = { :git => 'https://github.com/TamNgx179/AI-Assistant-for-Scam-Intervention.git' }
  s.static_framework = true
  s.dependency 'ExpoModulesCore'
  s.frameworks = 'UIKit'
  s.swift_version = '5.9'
  s.source_files = '**/*.{h,m,mm,swift}'
end