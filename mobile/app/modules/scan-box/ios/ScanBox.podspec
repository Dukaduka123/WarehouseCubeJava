Pod::Spec.new do |s|
  s.name           = 'ScanBox'
  s.version        = '1.0.0'
  s.summary        = 'The box scanner of WarehouseCube Scan'
  s.description    = 'The camera of the phone measuring a box: ARKit with the depth image of the LiDAR sensor, and the measuring library.'
  s.author         = ''
  s.homepage       = 'https://docs.expo.dev/modules/'
  s.platforms      = {
    :ios => '16.4'
  }
  s.source         = { git: '' }
  s.static_framework = true

  s.dependency 'ExpoModulesCore'
  s.frameworks = 'ARKit', 'SceneKit', 'Vision', 'AVFoundation'

  # Swift/Objective-C compatibility
  s.pod_target_xcconfig = {
    'DEFINES_MODULE' => 'YES',
  }

  # The measuring library is the Swift package in Measure (tested there by `swift test`); here its
  # sources are compiled into this module, without its tests and its package file.
  s.source_files = "*.swift", "Measure/Sources/**/*.swift"
end
